package com.endpix.nativeapp.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import com.endpix.nativeapp.ui.i18n
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 音效转换器: 按文件头/轨道探测真实格式(扩展名不符也能纠正), 解码为 PCM 后导出
 *  - WAV: 无损 PCM 16bit(保留源采样率/声道)
 *  - OGG: Opus 编码(48kHz, 可选码率, 有损高音质压缩)
 * 全部在调用线程同步执行, MainActivity 放到后台线程调用。
 */
object AudioConvert {

    data class Probe(
        val container: String,
        val codec: String,
        val mime: String,
        val sampleRate: Int,
        val channels: Int,
        val durationMs: Long,
        val bitrateKbps: Int,
        val magic: String,
        val mismatch: Boolean,
    )

    // ---------- 探测 ----------

    private fun containerOf(mime: String?): String = when {
        mime == null -> "未知"
        mime.contains("mpeg", true) -> "MP3"
        mime.contains("ogg", true) || mime.contains("opus", true) || mime.contains("vorbis", true) -> "OGG"
        mime.contains("flac", true) -> "FLAC"
        mime.contains("wav", true) || mime.contains("x-wav", true) -> "WAV"
        mime.contains("mp4", true) || mime.contains("m4a", true) -> "M4A"
        mime.contains("aac", true) -> "AAC"
        mime.contains("amr", true) -> "AMR"
        mime.contains("midi", true) -> "MIDI"
        mime == "audio/raw" -> "PCM"
        else -> mime.substringAfter('/').uppercase()
    }

    private fun codecOf(mime: String?): String = when {
        mime == null -> "未知"
        mime.contains("opus", true) -> "Opus"
        mime.contains("vorbis", true) -> "Vorbis"
        mime.contains("flac", true) -> "FLAC"
        mime.contains("mp4a", true) -> "AAC"
        mime.contains("aac", true) -> "AAC"
        mime.contains("mpeg", true) -> "MP3"
        mime.contains("amr", true) -> "AMR"
        mime.contains("pcm", true) || mime == "audio/raw" -> "PCM"
        mime.contains("midi", true) -> "MIDI"
        else -> mime.substringAfter('/').uppercase()
    }

    /** 读取文件头猜实际容器; 返回 "" 表示认不出 */
    fun sniffMagic(head: ByteArray): String {
        fun ascii(off: Int, len: Int): String {
            if (head.size < off + len) return ""
            return String(head, off, len, Charsets.US_ASCII)
        }
        if (ascii(0, 4) == "OggS") return "OGG"
        if (ascii(0, 4) == "fLaC") return "FLAC"
        if (ascii(0, 4) == "RIFF" && ascii(8, 4) == "WAVE") return "WAV"
        if (ascii(0, 3) == "ID3") return "MP3"
        if (ascii(0, 4) == "FORM" && (ascii(8, 4) == "AIFF" || ascii(8, 4) == "AIFC")) return "AIFF"
        if (ascii(0, 5) == "#!AMR") return "AMR"
        if (ascii(0, 4) == "MThd") return "MIDI"
        if (ascii(4, 4) == "ftyp") return "M4A"
        val b0 = if (head.isNotEmpty()) head[0].toInt() and 0xFF else -1
        val b1 = if (head.size > 1) head[1].toInt() and 0xFF else -1
        if (b0 == 0xFF && b1 >= 0 && (b1 and 0xE0) == 0xE0) return "MPEG"
        return ""
    }

    private fun extOf(name: String): String =
        name.substringAfterLast('.', "").lowercase()

    private fun expectedContainers(ext: String): Set<String> = when (ext) {
        "ogg", "oga", "opus", "ogx" -> setOf("OGG")
        "wav", "wave" -> setOf("WAV")
        "flac" -> setOf("FLAC")
        "mp3", "mp2", "mpeg" -> setOf("MP3")
        "m4a", "m4b", "mp4", "aac" -> setOf("M4A", "AAC")
        "amr" -> setOf("AMR")
        "mid", "midi" -> setOf("MIDI")
        "aif", "aiff" -> setOf("AIFF")
        "pcm", "raw" -> setOf("PCM")
        else -> emptySet()
    }

    private fun readHead(ctx: Context, uri: Uri, n: Int = 16): ByteArray {
        return try {
            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                val buf = ByteArray(n)
                var off = 0
                while (off < n) {
                    val r = ins.read(buf, off, n - off)
                    if (r <= 0) break
                    off += r
                }
                if (off == n) buf else buf.copyOf(off)
            } ?: ByteArray(0)
        } catch (_: Throwable) { ByteArray(0) }
    }

    private fun openExtractor(ctx: Context, uri: Uri): Pair<MediaExtractor, Int> {
        val ex = MediaExtractor()
        var opened = false
        try {
            ex.setDataSource(ctx, uri, null)
            opened = true
        } catch (_: Throwable) { }
        if (!opened) {
            try {
                ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    ex.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    opened = true
                }
            } catch (_: Throwable) { }
        }
        if (!opened) throw IllegalStateException(i18n("无法打开音频（文件可能已损坏）",
            "Cannot open audio (the file may be corrupted)",
            "Tidak bisa membuka audio (file mungkin rusak)"))
        var track = -1
        for (i in 0 until ex.trackCount) {
            val m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (m.startsWith("audio/")) { track = i; break }
        }
        if (track < 0) { ex.release(); throw IllegalStateException(i18n("文件里没有音频轨道",
            "No audio track in the file", "Tidak ada trek audio di file")) }
        ex.selectTrack(track)
        return ex to track
    }

    fun probe(ctx: Context, uri: Uri, displayName: String): Probe {
        val head = readHead(ctx, uri)
        val magic = sniffMagic(head)
        val (ex, track) = openExtractor(ctx, uri)
        try {
            val fmt = ex.getTrackFormat(track)
            val mime = fmt.getString(MediaFormat.KEY_MIME)
            val container = containerOf(mime)
            val codec = codecOf(mime)
            val sr = fmt.getIntOr(MediaFormat.KEY_SAMPLE_RATE, 0)
            val ch = fmt.getIntOr(MediaFormat.KEY_CHANNEL_COUNT, 0)
            val durUs = fmt.getLongOr(MediaFormat.KEY_DURATION, 0L)
            var br = fmt.getIntOr(MediaFormat.KEY_BIT_RATE, 0) / 1000
            if (br <= 0 && durUs > 0) {
                val size = try {
                    ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
                } catch (_: Throwable) { 0L }
                if (size > 0) br = (size * 8 / (durUs / 1000.0) / 1000.0).toInt()
            }
            val ext = extOf(displayName)
            val exp = expectedContainers(ext)
            // 文件头比轨道 mime 更能说明真实容器(WAV 的轨道 mime 常是 audio/raw)
            val magicContainer = when (magic) {
                "OGG", "FLAC", "WAV", "MP3", "M4A", "AIFF", "AMR", "MIDI" -> magic
                else -> ""
            }
            val actual = if (magicContainer.isNotEmpty()) magicContainer else container
            // 扩展名与真实容器都认得, 且对不上 → 标记需要纠正
            val mismatch = exp.isNotEmpty() && actual != "未知" && actual !in exp
            // raw/PCM 的 KEY_BIT_RATE 不可靠: 按文件大小/时长重算
            if (mime == "audio/raw" || br < 8) {
                val size = try {
                    ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
                } catch (_: Throwable) { 0L }
                if (size > 0 && durUs > 0) {
                    br = (size * 8.0 / (durUs / 1_000_000.0) / 1000.0).toInt()
                }
                if (br < 8 && sr > 0 && ch > 0) br = sr * ch * 16 / 1000
            }
            return Probe(
                container = actual, codec = codec, mime = mime ?: "",
                sampleRate = sr, channels = ch, durationMs = durUs / 1000,
                bitrateKbps = br, magic = magic, mismatch = mismatch,
            )
        } finally {
            ex.release()
        }
    }

    private fun MediaFormat.getIntOr(key: String, def: Int): Int =
        if (containsKey(key)) try { getInteger(key) } catch (_: Throwable) { def } else def

    private fun MediaFormat.getLongOr(key: String, def: Long): Long =
        if (containsKey(key)) try { getLong(key) } catch (_: Throwable) { def } else def

    // ---------- 解码公共部分 ----------

    private class PcmChunk(
        val bytes: ByteArray,
        val valid: Int,
        val encoding: Int,
        val channels: Int,
        val sampleRate: Int,
        val ptsUs: Long,
    )

    /**
     * 解码音频轨为 PCM, 每个输出缓冲回调一次; onPcm 返回 false 可中止。
     * 返回最终的采样率/声道/时长(供写头/重采样)。
     */
    private fun decode(
        ctx: Context,
        uri: Uri,
        onProgress: (Int) -> Unit,
        onPcm: (PcmChunk) -> Boolean,
    ) {
        val (ex, track) = openExtractor(ctx, uri)
        val srcFmt = ex.getTrackFormat(track)
        val mime = srcFmt.getString(MediaFormat.KEY_MIME)
            ?: throw IllegalStateException(i18n("无法识别音频编码", "Unrecognized audio codec",
                "Codec audio tidak dikenali"))
        val durationUs = srcFmt.getLongOr(MediaFormat.KEY_DURATION, 0L)
        val decoder = try {
            MediaCodec.createDecoderByType(mime)
        } catch (e: Throwable) {
            ex.release()
            throw IllegalStateException(i18n("设备不支持解码 $mime", "Device cannot decode $mime",
                "Perangkat tidak bisa mendekode $mime"))
        }
        var outCh = srcFmt.getIntOr(MediaFormat.KEY_CHANNEL_COUNT, 2).coerceAtLeast(1)
        var outRate = srcFmt.getIntOr(MediaFormat.KEY_SAMPLE_RATE, 44100).coerceAtLeast(1)
        var pcmEnc = AudioFormat.ENCODING_PCM_16BIT
        val info = MediaCodec.BufferInfo()
        val buf = ByteArray(1 shl 20)
        try {
            decoder.configure(srcFmt, null, null, 0)
            decoder.start()
            var inputEos = false
            var outputEos = false
            var lastPts = 0L
            while (!outputEos) {
                if (!inputEos) {
                    val ii = decoder.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val ib = decoder.getInputBuffer(ii)
                        if (ib == null) {
                            decoder.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEos = true
                        } else {
                            ib.clear()
                            val sz = ex.readSampleData(ib, 0)
                            if (sz < 0) {
                                decoder.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEos = true
                            } else {
                                val pts = ex.sampleTime
                                if (pts > 0) lastPts = pts
                                decoder.queueInputBuffer(ii, 0, sz, pts, 0)
                                ex.advance()
                            }
                        }
                    }
                }
                when (val oi = decoder.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = decoder.outputFormat
                        outCh = of.getIntOr(MediaFormat.KEY_CHANNEL_COUNT, outCh).coerceAtLeast(1)
                        outRate = of.getIntOr(MediaFormat.KEY_SAMPLE_RATE, outRate).coerceAtLeast(1)
                        pcmEnc = of.getIntOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> { }
                    else -> if (oi >= 0) {
                        val ob = decoder.getOutputBuffer(oi)
                        var keep = true
                        if (ob != null && info.size > 0) {
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            val n = info.size
                            if (n <= buf.size) {
                                ob.get(buf, 0, n)
                                keep = onPcm(PcmChunk(buf, n, pcmEnc, outCh, outRate, info.presentationTimeUs))
                            } else {
                                val tmp = ByteArray(n)
                                ob.get(tmp, 0, n)
                                keep = onPcm(PcmChunk(tmp, n, pcmEnc, outCh, outRate, info.presentationTimeUs))
                            }
                        }
                        decoder.releaseOutputBuffer(oi, false)
                        if (!keep) { outputEos = true }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputEos = true
                        if (durationUs > 0 && info.presentationTimeUs > 0) {
                            onProgress((info.presentationTimeUs * 100L / durationUs).toInt().coerceIn(0, 100))
                        }
                    }
                }
            }
            onProgress(100)
        } finally {
            try { decoder.stop() } catch (_: Throwable) { }
            try { decoder.release() } catch (_: Throwable) { }
            ex.release()
        }
    }

    /** 解码输出 → PCM16 little-endian 字节(8bit/float 会转换) */
    private fun toPcm16Bytes(c: PcmChunk, out: FileOutputStream, counter: LongArray) {
        val n = c.valid
        when (c.encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val bb = ByteBuffer.wrap(c.bytes, 0, n).order(ByteOrder.LITTLE_ENDIAN)
                val shorts = ShortArray(n / 4)
                for (i in shorts.indices) {
                    val f = bb.float.coerceIn(-1f, 1f)
                    shorts[i] = (f * 32767f).toInt().toShort()
                }
                val ob = ByteBuffer.allocate(shorts.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                ob.asShortBuffer().put(shorts)
                out.write(ob.array())
                counter[0] += ob.array().size
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                val shorts = ShortArray(n)
                for (i in 0 until n) {
                    shorts[i] = (((c.bytes[i].toInt() and 0xFF) - 128) shl 8).toShort()
                }
                val ob = ByteBuffer.allocate(shorts.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                ob.asShortBuffer().put(shorts)
                out.write(ob.array())
                counter[0] += ob.array().size
            }
            else -> {
                // 16bit PCM: 原样写入(保证偶数长度)
                val len = n and 1.inv()
                out.write(c.bytes, 0, len)
                counter[0] += len
            }
        }
    }

    // ---------- WAV ----------

    fun toWav(ctx: Context, uri: Uri, outUri: Uri, onProgress: (Int) -> Unit) {
        val tmp = File.createTempFile("endpix_audio_", ".pcm", ctx.cacheDir)
        var dataBytes = 0L
        var outRate = 44100
        var outCh = 2
        try {
            FileOutputStream(tmp).use { fos ->
                val count = LongArray(1)
                decode(ctx, uri, onProgress) { c ->
                    outRate = c.sampleRate
                    outCh = c.channels
                    toPcm16Bytes(c, fos, count)
                    true
                }
                fos.flush()
                fos.fd.sync()
                dataBytes = count[0]
            }
            val os = ctx.contentResolver.openOutputStream(outUri)
                ?: throw IllegalStateException(i18n("无法写入目标文件", "Cannot write target file",
                    "Tidak bisa menulis file tujuan"))
            os.use { out ->
                out.write(wavHeader(dataBytes, outRate, outCh))
                FileInputStream(tmp).use { ins -> ins.copyTo(out, 1 shl 16) }
                out.flush()
            }
            onProgress(100)
        } finally {
            tmp.delete()
        }
    }

    /**
     * 游戏音效模式: 解码后按目标采样率/声道重采样, 再写 WAV(PCM16).
     * 供单条音效 1MB 解码 PCM 上限使用; 调用方先检查时长.
     */
    fun toWavProfile(
        ctx: Context,
        uri: Uri,
        outUri: Uri,
        targetRate: Int,
        targetChannels: Int,
        onProgress: (Int) -> Unit,
    ) {
        val tmp = File.createTempFile("endpix_audio_rw_", ".pcm", ctx.cacheDir)
        val outRate = targetRate.coerceIn(8000, 48000)
        val outCh = targetChannels.coerceIn(1, 2)
        try {
            FileOutputStream(tmp).use { fos ->
                val resampler = LinearResampler { shorts, n ->
                    val bb = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
                    bb.asShortBuffer().put(shorts, 0, n)
                    fos.write(bb.array(), 0, n * 2)
                }
                var inited = false
                decode(ctx, uri, onProgress) { c ->
                    val shorts = pcm16Shorts(c)
                    if (shorts != null && shorts.isNotEmpty()) {
                        if (!inited) {
                            resampler.configure(c.sampleRate, c.channels, outCh, outRate)
                            inited = true
                        }
                        resampler.push(shorts, shorts.size / c.channels)
                    }
                    true
                }
                resampler.flush()
                fos.flush()
                fos.fd.sync()
            }
            val dataBytes = tmp.length()
            val os = ctx.contentResolver.openOutputStream(outUri)
                ?: throw IllegalStateException(i18n("无法写入目标文件", "Cannot write target file",
                    "Tidak bisa menulis file tujuan"))
            os.use { out ->
                out.write(wavHeader(dataBytes, outRate, outCh))
                FileInputStream(tmp).use { ins -> ins.copyTo(out, 1 shl 16) }
                out.flush()
            }
            onProgress(100)
        } finally {
            tmp.delete()
        }
    }

    private fun wavHeader(dataBytes: Long, sampleRate: Int, channels: Int): ByteArray {
        val ch = channels.coerceIn(1, 8)
        val sr = sampleRate.coerceAtLeast(1)
        val bits = 16
        val byteRate = sr * ch * bits / 8
        val blockAlign = ch * bits / 8
        val total = (36 + dataBytes).coerceAtMost(0xFFFFFFFFL).toInt()
        val dataLen = dataBytes.coerceAtMost(0xFFFFFFFFL).toInt()
        val bb = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(total)
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16)
        bb.putShort(1)                      // PCM
        bb.putShort(ch.toShort())
        bb.putInt(sr)
        bb.putInt(byteRate)
        bb.putShort(blockAlign.toShort())
        bb.putShort(bits.toShort())
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(dataLen)
        return bb.array()
    }

    // ---------- OGG / Opus ----------

    fun toOgg(ctx: Context, uri: Uri, outUri: Uri, kbps: Int,
              forceChannels: Int = 0, onProgress: (Int) -> Unit) {
        val tmp = File.createTempFile("endpix_audio_", ".ogg", ctx.cacheDir)
        var muxer: MediaMuxer? = null
        var encoder: MediaCodec? = null
        try {
            val mux = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
            muxer = mux
            var trackIndex = -1
            var muxStarted = false
            val info = MediaCodec.BufferInfo()

            // 先用源格式建编码器(48k); 声道 1/2, 解码回调里重采样后送入
            var dstCh = 2
            var enc: MediaCodec? = null
            var inputEos = false

            fun drainEncoder(end: Boolean) {
                val e = enc ?: return
                var spins = 0
                while (spins++ < 2000) {
                    val oi = e.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                    if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (!end) return
                    } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (!muxStarted) {
                            trackIndex = mux.addTrack(e.outputFormat)
                            if (trackIndex < 0) throw IllegalStateException(i18n(
                                "OGG 封装不支持 Opus 轨道", "OGG muxer does not support Opus tracks",
                                "Muxer OGG tidak mendukung trek Opus"))
                            mux.start()
                            muxStarted = true
                        }
                    } else if (oi >= 0) {
                        val ob = e.getOutputBuffer(oi)
                        if (ob != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            if (muxStarted && trackIndex >= 0) mux.writeSampleData(trackIndex, ob, info)
                        }
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        e.releaseOutputBuffer(oi, false)
                        if (eos) { inputEos = true; return }
                    }
                }
            }

            var ptsUs = 0L
            var pending = ShortArray(0)
            var pendingN = 0

            fun submit(frames: Int) {
                val e = enc ?: return
                var off = 0
                while (off < frames) {
                    val n = minOf(960, frames - off)
                    var ii = -1
                    var guard = 0
                    while (ii < 0 && guard++ < 400) {
                        ii = e.dequeueInputBuffer(5_000)
                        if (ii < 0) drainEncoder(false)
                    }
                    if (ii < 0) throw IllegalStateException(i18n("Opus 编码器输入超时",
                        "Opus encoder input timed out", "Input encoder Opus timeout"))
                    val ib = e.getInputBuffer(ii)
                    if (ib == null) throw IllegalStateException(i18n("Opus 编码器输入缓冲为空",
                        "Opus encoder input buffer is empty", "Buffer input encoder Opus kosong"))
                    ib.clear()
                    ib.order(ByteOrder.LITTLE_ENDIAN)
                    val sb = ib.asShortBuffer()
                    sb.put(pending, off * dstCh, n * dstCh)
                    e.queueInputBuffer(ii, 0, n * dstCh * 2, ptsUs, 0)
                    ptsUs += n * 1_000_000L / 48000
                    off += n
                    drainEncoder(false)
                }
            }

            fun pushShorts(shorts: ShortArray, n: Int) {
                // 追加到待编码队列, 满 960 帧就送编码器
                val need = pendingN + n
                if (need > pending.size) {
                    var cap = maxOf(pending.size * 2, need)
                    if (cap < 2048) cap = 2048
                    pending = pending.copyOf(cap)
                }
                System.arraycopy(shorts, 0, pending, pendingN, n)
                pendingN += n
                val frameBytes = dstCh
                val frames = pendingN / frameBytes
                val usable = frames / 960 * 960
                if (usable > 0) {
                    submit(usable)
                    val rest = pendingN - usable * frameBytes
                    if (rest > 0) System.arraycopy(pending, usable * frameBytes, pending, 0, rest)
                    pendingN = rest
                }
            }

            // 解码 → PCM16 → 重采样(48k) → 编码
            val resampler = LinearResampler { shorts, n -> pushShorts(shorts, n) }
            var inited = false
            decode(ctx, uri, onProgress) { c ->
                val shorts = pcm16Shorts(c)
                if (shorts != null && shorts.isNotEmpty()) {
                    val frames = shorts.size / c.channels
                    dstCh = if (forceChannels in 1..2) forceChannels else if (c.channels == 1) 1 else 2
                    if (!inited) {
                        val f = MediaFormat.createAudioFormat(
                            MediaFormat.MIMETYPE_AUDIO_OPUS, 48000, dstCh
                        )
                        f.setInteger(MediaFormat.KEY_BIT_RATE, kbps.coerceIn(16, 510) * 1000)
                        f.setInteger(MediaFormat.KEY_CHANNEL_COUNT, dstCh)
                        f.setInteger(MediaFormat.KEY_SAMPLE_RATE, 48000)
                        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 65536)
                        val e = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
                        e.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        e.start()
                        enc = e; encoder = e
                        resampler.configure(c.sampleRate, c.channels, dstCh)
                        inited = true
                    }
                    resampler.push(shorts, frames)
                }
                true
            }
            val e = enc ?: throw IllegalStateException(i18n("没有可解码的音频数据",
                "No decodable audio data", "Tidak ada data audio yang bisa didekode"))
            resampler.flush()
            if (pendingN > 0) {
                // 最后不足 20ms 的部分补静音成整帧再送编码器(部分编码器只收整帧)
                if (pendingN % dstCh != 0) pendingN -= pendingN % dstCh
                if (pendingN > 0) {
                    val need = 960 * dstCh
                    if (pending.size < need) pending = pending.copyOf(need)
                    java.util.Arrays.fill(pending, pendingN, need, 0)
                    submit(960)
                    pendingN = 0
                }
            }
            // EOS
            var guard = 0
            while (!inputEos && guard++ < 400) {
                val ii = e.dequeueInputBuffer(5_000)
                if (ii >= 0) {
                    e.queueInputBuffer(ii, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                }
                drainEncoder(true)
            }
            if (!muxStarted) throw IllegalStateException(i18n("Opus 编码无输出",
                "Opus encoder produced no output", "Encoder Opus tidak menghasilkan output"))

            mux.stop()
            mux.release()
            muxer = null

            val os = ctx.contentResolver.openOutputStream(outUri)
                ?: throw IllegalStateException(i18n("无法写入目标文件", "Cannot write target file",
                    "Tidak bisa menulis file tujuan"))
            os.use { out ->
                FileInputStream(tmp).use { ins -> ins.copyTo(out, 1 shl 16) }
                out.flush()
            }
            onProgress(100)
        } finally {
            try { encoder?.stop() } catch (_: Throwable) { }
            try { encoder?.release() } catch (_: Throwable) { }
            try { muxer?.stop() } catch (_: Throwable) { }
            try { muxer?.release() } catch (_: Throwable) { }
            tmp.delete()
        }
    }

    /** PCM chunk → interleaved short array(按源声道), 失败返回 null */
    private fun pcm16Shorts(c: PcmChunk): ShortArray? {
        val n = c.valid
        return when (c.encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val bb = ByteBuffer.wrap(c.bytes, 0, n).order(ByteOrder.LITTLE_ENDIAN)
                val out = ShortArray(n / 4)
                for (i in out.indices) {
                    out[i] = (bb.float.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                }
                out
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                val out = ShortArray(n)
                for (i in 0 until n) {
                    out[i] = (((c.bytes[i].toInt() and 0xFF) - 128) shl 8).toShort()
                }
                out
            }
            else -> {
                val len = n and 1.inv()
                val bb = ByteBuffer.wrap(c.bytes, 0, len).order(ByteOrder.LITTLE_ENDIAN)
                val out = ShortArray(len / 2)
                bb.asShortBuffer().get(out)
                out
            }
        }
    }

    /**
     * 线性重采样到 48kHz, 输出交错 ShortArray; 声道 >2 时取前 2 路, 单声道保持单声道。
     * 只做转换器用途, 不追求母带级; 音高/时长正确。
     */
    private class LinearResampler(private val sink: (ShortArray, Int) -> Unit) {
        private var srcRate = 48000
        private var srcCh = 2
        private var dstCh = 2
        private var dstRate = 48000
        private val step get() = srcRate.toDouble() / dstRate.toDouble()
        private var phase = 0.0
        private var inited = false
        private var prev = DoubleArray(2)
        private var out = ShortArray(8192)
        private var outN = 0

        fun configure(rate: Int, sch: Int, dch: Int, drate: Int = 48000) {
            srcRate = rate.coerceIn(8000, 192000)
            srcCh = sch.coerceIn(1, 8)
            dstCh = dch.coerceIn(1, 2)
            dstRate = drate.coerceIn(8000, 48000)
            prev = DoubleArray(srcCh)
            phase = 0.0
            inited = false
        }

        private fun emit(curFrame: Int, input: ShortArray, t: Double) {
            for (ch in 0 until dstCh) {
                val srcIdx = ch.coerceAtMost(srcCh - 1)
                val cur = input[curFrame * srcCh + srcIdx].toDouble()
                val v = (prev[ch] + (cur - prev[ch]) * t).toInt().coerceIn(-32768, 32767).toShort()
                if (outN >= out.size) {
                    sink(out, outN)
                    outN = 0
                }
                out[outN++] = v
            }
        }

        fun push(input: ShortArray, frames: Int) {
            if (frames <= 0) return
            var i = 0
            if (!inited) {
                for (ch in 0 until srcCh) prev[ch] = input[ch].toDouble()
                // 首帧直接输出一次
                for (ch in 0 until dstCh) {
                    if (outN >= out.size) { sink(out, outN); outN = 0 }
                    out[outN++] = prev[ch.coerceAtMost(srcCh - 1)].toInt().toShort()
                }
                phase = step
                inited = true
                i = 1
            }
            while (i < frames) {
                while (phase < 1.0) {
                    emit(i, input, phase)
                    phase += step
                }
                phase -= 1.0
                for (ch in 0 until srcCh) prev[ch] = input[i * srcCh + ch].toDouble()
                i++
            }
        }

        fun flush() {
            if (outN > 0) { sink(out, outN); outN = 0 }
        }
    }
}
