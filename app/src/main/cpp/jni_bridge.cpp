#include <jni.h>
#include <android/native_window_jni.h>
#include <android/log.h>
#include <zlib.h>
#include <atomic>
#include <chrono>
#include <string>
#include <cstring>
#include <cctype>
#include <mutex>
#include <unistd.h>
#include "engine/engine.h"
#include "raster/raster.h"
extern "C" {
#include "sam/sam.h"
#include "sam/reciter.h"
#include "sam/render.h"
}

namespace endpix { std::string runCanvasBench(); }

// 调试: MapDoc 撤销/重做历史全类型持久化自测(独立内存 MapDoc + 临时文件, 不碰用户数据)
static std::string runHistSelfTest(const std::string& base) {
    using namespace endpix;
    std::string log;
    int fails = 0;
    auto chk = [&](bool ok, const char* name) {
        if (!ok) { fails++; log += " FAIL:"; log += name; log += ";"; }
    };
    const std::string f = base + "_map.emap";
    const std::string f2 = base + "_map2.emap";
    {
        MapDoc d;
        d.create(16, 16, 16, 16, 2);
        // 13 步覆盖全部步骤类型
        d.beginStroke(0); chk(d.set(0, 1, 1, 5), "set0a"); chk(d.set(0, 2, 2, 6), "set0b"); d.endStroke();
        d.setLayerVisible(1, false);
        d.setLayerOpacity(1, 0.25f, true);
        d.setLayerName(0, "L0x");
        d.addLayer(1, "Trig"); // 插到 active+1=1 -> [L1,Trig,L2]
        int oid = d.addObject(1, 100, 200, 300, 400, "Obj1", "typeA", "p=1");
        chk(oid > 0, "addObject");
        d.recordObjectAdd(1, oid);
        if (const auto* oo = d.findObject(1, oid)) {
            MapDoc::MapObject no = *oo;
            no.x = 555; no.name = "Obj1b";
            chk(d.updateObject(1, no), "updateObject");
        } else chk(false, "findObjectForUpdate");
        chk(d.removeObject(1, oid), "removeObject");
        MapDoc::TileProp tp; tp.name = "tp"; tp.tags = "a,b"; tp.flags = 1;
        d.setTileProp(7, tp);
        d.removeTileProp(7);
        chk(d.moveLayer(0, 2), "moveLayer"); // [Trig,L2,L1]
        d.beginStroke(2); chk(d.set(2, 3, 3, 9), "set2"); d.endStroke();
        chk(d.removeLayer(1), "removeLayer"); // 移除 L2 -> [Trig,L1]
        chk(d.undoCount() == 13, "pre_undo_count");
        chk(d.save(f), "save_map");
        chk(d.saveHistory(f + ".hist"), "save_hist");
        MapDoc d2;
        chk(d2.load(f), "load_map");
        int hn = d2.loadHistory(f + ".hist");
        log += " loaded=" + std::to_string(hn);
        chk(hn == 13, "load_count");
        chk(d2.undoCount() == 13 && d2.redoCount() == 0, "load_stacks");
        // 撤销全部 -> 初始状态
        for (int i = 0; i < 13; i++) d2.undo();
        chk(d2.undoCount() == 0 && d2.redoCount() == 13, "undo_all_counts");
        chk(d2.layerCount == 2, "undo_layerCount");
        chk(d2.layers[0].name == "图层 1", "undo_name0");
        chk(d2.layers[1].name == "图层 2", "undo_name1");
        chk(d2.layers[1].visible && d2.layers[1].locked == false, "undo_vis");
        chk(std::abs(d2.layers[1].opacity - 1.f) < 0.001f, "undo_opacity");
        chk(d2.layers[1].objects.empty(), "undo_objects");
        chk(d2.tileProps.empty(), "undo_props");
        chk(d2.get(0, 1, 1) == 0 && d2.get(0, 2, 2) == 0, "undo_tiles");
        chk(d2.activeLayer == 0, "undo_active");
        // 重做全部 -> 保存前最终状态
        for (int i = 0; i < 13; i++) d2.redo();
        chk(d2.undoCount() == 13 && d2.redoCount() == 0, "redo_all_counts");
        chk(d2.layerCount == 2, "redo_layerCount");
        chk(d2.layers[0].type == 1 && d2.layers[0].name == "Trig", "redo_trig");
        chk(d2.layers[0].objects.empty(), "redo_objects");
        chk(d2.layers[1].name == "L0x" && d2.layers[1].visible, "redo_l0");
        chk(d2.get(1, 3, 3) == 9, "redo_tile");
        chk(d2.tileProp(7) == nullptr, "redo_props");
        // 只带 redo 的历史也能落盘恢复(撤销5步后保存)
        for (int i = 0; i < 5; i++) d2.undo();
        chk(d2.undoCount() == 8 && d2.redoCount() == 5, "redo_only_pre");
        chk(d2.save(f2), "save2_map");
        chk(d2.saveHistory(f2 + ".hist"), "save2_hist");
        MapDoc d3;
        chk(d3.load(f2), "load2_map");
        int hn3 = d3.loadHistory(f2 + ".hist");
        log += " redo_only=" + std::to_string(hn3);
        chk(hn3 == 13 && d3.undoCount() == 8 && d3.redoCount() == 5, "redo_only_load");
        d3.redo();
        chk(d3.undoCount() == 9 && d3.redoCount() == 4, "redo_only_step");
    }
    {
        MapDoc s1;
        s1.scratchW = 4; s1.scratchH = 4;
        s1.beginStroke(MapDoc::SCRATCH_LAYER);
        chk(s1.set(MapDoc::SCRATCH_LAYER, 1, 2, 11), "scratch_set");
        s1.endStroke();
        chk(s1.undoCount() == 1, "scratch_count_pre");
        const std::string sf = base + "_scratch.eps.hist";
        chk(s1.saveScratchHistory(sf), "scratch_save_hist");
        MapDoc s2;
        s2.scratchW = 4; s2.scratchH = 4;
        s2.set(MapDoc::SCRATCH_LAYER, 1, 2, 11);
        chk(s2.undoCount() == 0, "scratch_s2_pre");
        int sn = s2.loadScratchHistory(sf);
        log += " scratch=" + std::to_string(sn);
        chk(sn == 1 && s2.undoCount() == 1, "scratch_load_count");
        s2.undo();
        chk(s2.get(MapDoc::SCRATCH_LAYER, 1, 2) == 0, "scratch_undo");
        s2.redo();
        chk(s2.get(MapDoc::SCRATCH_LAYER, 1, 2) == 11, "scratch_redo");
    }
    return (fails == 0 ? std::string("OK") : std::string("FAILS=") + std::to_string(fails)) + log;
}

static endpix::Engine* gEngine = nullptr;
static ANativeWindow* gWindow = nullptr;
// Surface 销毁(如打开 SAF 选文件)后引擎短暂为 null, 返回时 ActivityResult 回调
// 可能早于 surfaceCreated。导出类 JNI 入口统一等待引擎重建, 避免 "err no engine"。
static std::atomic<bool> gEngineReady{false};
// 引擎实例代数: 每次成功创建新 Engine +1; 地图单位叠层据此检测引擎重建(切后台/锁屏回来)并重新上传精灵.
static std::atomic<int> gEngineEpoch{0};

static endpix::Engine* waitEngine(int timeoutMs) {
    if (!gEngineReady.load(std::memory_order_acquire)) {
        const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(timeoutMs);
        while (!gEngineReady.load(std::memory_order_acquire) &&
               std::chrono::steady_clock::now() < deadline) {
            usleep(20000);
        }
    }
    return gEngineReady.load(std::memory_order_acquire) ? gEngine : nullptr;
}

static bool gFreshEngine = false;

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeStart(JNIEnv* env, jobject, jobject surface, jint vw, jint vh, jint cw, jint ch, jint layers) {
    ANativeWindow* win = ANativeWindow_fromSurface(env, surface);
    if (!win) return JNI_FALSE;
    // 同一个 Surface 且引擎还活着: 直接复用
    if (gEngine && gWindow == win && gEngine->isRunning()) {
        ANativeWindow_release(win);
        return JNI_TRUE;
    }
    // Surface 变了, 或渲染线程已经退出(长时间后台 GL context 丢失/初始化失败): 整机重建
    gFreshEngine = false;
    gEngineReady.store(false, std::memory_order_release);
    if (gEngine) {
        gEngine->stop();
        delete gEngine;
        gEngine = nullptr;
    }
    if (gWindow) { ANativeWindow_release(gWindow); gWindow = nullptr; }
    gWindow = win;
    gEngine = new endpix::Engine();
    gFreshEngine = true;
    if (!gEngine->start(gWindow, vw, vh, cw, ch, layers)) {
        delete gEngine; gEngine = nullptr;
        ANativeWindow_release(gWindow); gWindow = nullptr;
        return JNI_FALSE;
    }
    gEngineReady.store(true, std::memory_order_release);
    gEngineEpoch.fetch_add(1, std::memory_order_release);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeIsAlive(JNIEnv*, jobject) {
    return (gEngine && gEngine->isRunning()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeStop(JNIEnv*, jobject) {
    gFreshEngine = false;
    gEngineReady.store(false, std::memory_order_release);
    if (gEngine) {
        gEngine->stop();
        delete gEngine;
        gEngine = nullptr;
    }
    if (gWindow) { ANativeWindow_release(gWindow); gWindow = nullptr; }
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeGetView(JNIEnv* env, jobject) {
    jfloatArray arr = env->NewFloatArray(3);
    if (!arr) return nullptr;
    float v[3] = {0.f, 0.f, 0.f};
    if (gEngine) gEngine->viewState(&v[0], &v[1], &v[2]);
    env->SetFloatArrayRegion(arr, 0, 3, v);
    return arr;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeCanvasView(JNIEnv* env, jobject) {
    jfloatArray arr = env->NewFloatArray(7);
    if (!arr) return nullptr;
    float v[7] = {0.f, 0.f, 0.f, 0.f, 0.f, 0.f, 0.f};
    if (gEngine) gEngine->canvasViewState(&v[0]);
    env->SetFloatArrayRegion(arr, 0, 7, v);
    return arr;
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetView(JNIEnv*, jobject, jfloat z, jfloat px, jfloat py) {
    if (gEngine) gEngine->requestSetView(z, px, py);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeResetView(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestResetView();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeResize(JNIEnv*, jobject, jint vw, jint vh) {
    if (gEngine) gEngine->resize(vw, vh);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeFrameCount(JNIEnv*, jobject) {
    return gEngine ? (jint)gEngine->frameCountNow() : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeLayerCount(JNIEnv*, jobject) {
    return gEngine ? (jint)gEngine->layerCountNow() : 0;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeCanvasSize(JNIEnv* env, jobject) {
    jintArray arr = env->NewIntArray(4);
    if (!arr) return nullptr;
    jint v[4] = { 0, 0, 0, 0 };
    if (gEngine) gEngine->canvasSize(&v[0], &v[1], &v[2]);
    env->SetIntArrayRegion(arr, 0, 4, v);
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeRequestRedraw(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestRedraw();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeTouch(JNIEnv*, jobject, jint action, jfloat x, jfloat y,
                                                   jlong timeMs) {
    if (gEngine) gEngine->touch(action, x, y, (int64_t)timeMs);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeZoom(JNIEnv*, jobject, jfloat factor, jfloat fx, jfloat fy) {
    if (gEngine) gEngine->zoom(factor, fx, fy);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeBeginZoom(JNIEnv*, jobject, jfloat fx, jfloat fy) {
    if (gEngine) gEngine->beginZoomGesture(fx, fy);
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeZoomGesture(JNIEnv*, jobject, jfloat factor, jfloat fx, jfloat fy) {
    if (gEngine) gEngine->zoomGesture(factor, fx, fy);
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeEndZoom(JNIEnv*, jobject) {
    if (gEngine) gEngine->endZoomGesture();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeCancelSelectionGesture(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestCancelSelectionGesture();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeCancelFirstStroke(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestCancelFirstStroke();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativePan(JNIEnv*, jobject, jfloat dx, jfloat dy) {
    if (gEngine) gEngine->pan(dx, dy);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetMode(JNIEnv*, jobject, jint m) {
    if (gEngine) gEngine->setMode(m);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetInsets(JNIEnv*, jobject, jint l, jint t, jint r, jint b) {
    if (gEngine) gEngine->setInsets((int)l, (int)t, (int)r, (int)b);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetTool(JNIEnv*, jobject, jint t) {
    if (gEngine) gEngine->setTool((int)t);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetBrushBuildup(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->setBrushBuildup(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetBrush(JNIEnv*, jobject, jfloat px, jint argb) {
    if (gEngine) gEngine->setBrush((float)px, (uint32_t)argb);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetBrushStyle(JNIEnv*, jobject,
        jint shape, jint hardness, jint spacing, jint scatter, jint aspect, jint angle, jint flow) {
    if (gEngine) gEngine->setBrushStyle((int)shape, (int)hardness, (int)spacing,
        (int)scatter, (int)aspect, (int)angle, (int)flow);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetBrushChain(JNIEnv*, jobject, jint on, jint intervalPx, jint depthPct) {
    if (gEngine) gEngine->setBrushChain((int)on, (int)intervalPx, (int)depthPct);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetChainPalette(JNIEnv* env, jobject, jintArray colors) {
    if (!gEngine || !colors) return;
    const jsize n = env->GetArrayLength(colors);
    if (n < 0) return;
    std::vector<uint32_t> buf((size_t)n);
    if (n > 0) {
        jint* src = env->GetIntArrayElements(colors, nullptr);
        if (!src) return;
        for (jsize i = 0; i < n; i++) buf[(size_t)i] = (uint32_t)src[i];
        env->ReleaseIntArrayElements(colors, src, JNI_ABORT);
    }
    gEngine->setChainPalette(buf);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeLayerOp(JNIEnv*, jobject, jint op, jint arg) {
    if (gEngine) gEngine->layerOp((int)op, (int)arg);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeLayerMeta(JNIEnv* env, jobject) {
    std::string s = gEngine ? gEngine->layerMetaJoined() : std::string();
    return env->NewStringUTF(s.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetLayerName(JNIEnv* env, jobject, jint idx, jstring name) {
    if (!gEngine || !name) return;
    const char* p = env->GetStringUTFChars(name, nullptr);
    if (p) {
        gEngine->requestSetLayerName((int)idx, std::string(p));
        env->ReleaseStringUTFChars(name, p);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetLayerOpacity(JNIEnv*, jobject, jint idx, jint permille) {
    if (gEngine) gEngine->requestSetLayerOpacity((int)idx, (float)permille / 1000.f);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeUndo(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestUndo();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeRedo(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestRedo();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetFillTolerance(JNIEnv*, jobject, jint t) {
    if (gEngine) gEngine->setFillTolerance((int)t);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetEraseMode(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->setEraseMode(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeDeselect(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestDeselect();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSelectAll(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestSelectAll();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeZoomFit(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestZoomFit();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeFlip(JNIEnv*, jobject, jint horizontal) {
    if (gEngine) gEngine->requestFlip(horizontal != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeGrayscale(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestGrayscale();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetGrayView(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->setGrayView(on != 0);
}

// 极限性能模式: 默认关(稳定优先, 走通用合成); 打开才启用快速合成/单层 mip 快路
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetExtremePerf(JNIEnv*, jobject, jint on) {
    __android_log_print(ANDROID_LOG_INFO, "endpix", "extreme perf %d", (int)on);
    endpix::raster::setFastComposeEnabled(on != 0);
}

// SAM 复古语音合成(Software Automatic Mouth): 英文文本 → 22050Hz 8-bit 无符号单声道 PCM。
// 返回空数组表示文本无法转音素/合成失败。SAM 内部是全局状态, 串行调用。
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSamRender(JNIEnv* env, jobject, jstring jtext,
                                                       jint pitch, jint speed, jint mouth,
                                                       jint throat, jboolean phonetic,
                                                       jboolean toneMode) {
    static std::mutex samMu;
    std::lock_guard<std::mutex> lk(samMu);
    char input[256];
    memset(input, 0, sizeof(input));
    const char* utf = jtext ? env->GetStringUTFChars(jtext, nullptr) : nullptr;
    if (utf) {
        size_t n = strlen(utf);
        if (n > 240) n = 240;
        memcpy(input, utf, n);
        env->ReleaseStringUTFChars(jtext, utf);
    }
    for (int i = 0; input[i]; i++) input[i] = (char)toupper((unsigned char)input[i]);
    if (phonetic == JNI_TRUE) {
        // 已是 SAM 音素串(拼音映射): 用 0x9B 结束, 跳过英文 reciter
        strncat(input, "\x9b", sizeof(input) - strlen(input) - 1);
    } else {
        strncat(input, "[", sizeof(input) - strlen(input) - 1);
        if (!TextToPhonemes((unsigned char*)input)) {
            __android_log_print(ANDROID_LOG_INFO, "endpix", "sam: phoneme failed");
            return env->NewByteArray(0);
        }
    }
    SetInput(input);
    SetPitch((unsigned char)(pitch < 0 ? 0 : pitch > 255 ? 255 : pitch));
    SetSpeed((unsigned char)(speed < 0 ? 0 : speed > 255 ? 255 : speed));
    SetMouth((unsigned char)(mouth < 0 ? 0 : mouth > 255 ? 255 : mouth));
    SetThroat((unsigned char)(throat < 0 ? 0 : throat > 255 ? 255 : throat));
    // 声调模式: 音素串里元音后的 1-4 当声调标记, 引擎按元音做音高曲线
    stressAsTone = (toneMode == JNI_TRUE) ? 1 : 0;
    if (!SAMMain()) {
        __android_log_print(ANDROID_LOG_INFO, "endpix", "sam: SAMMain failed");
        return env->NewByteArray(0);
    }
    const int n = GetBufferLength() / 50;
    __android_log_print(ANDROID_LOG_INFO, "endpix", "sam: %d samples", n);
    if (n <= 0) return env->NewByteArray(0);
    jbyteArray arr = env->NewByteArray(n);
    if (arr) env->SetByteArrayRegion(arr, 0, n, (const jbyte*)GetBuffer());
    return arr;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeCanvasRect(JNIEnv* env, jobject) {
    int r[4] = {0, 0, 0, 0};
    if (gEngine) gEngine->canvasScreenRect(r);
    jintArray out = env->NewIntArray(4);
    if (out) env->SetIntArrayRegion(out, 0, 4, r);
    return out;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetShapeSize(JNIEnv*, jobject, jfloat px) {
    if (gEngine) gEngine->setShapeSize(px);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetSelAllLayers(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->setSelAllLayers(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetSelShape(JNIEnv*, jobject, jint shape) {
    if (gEngine) gEngine->setSelShape((int)shape);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetOnion(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->setOnion(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeNewDocument(JNIEnv*, jobject, jint w, jint h) {
    if (gEngine) gEngine->requestNewDocument((int)w, (int)h);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeResizeCanvas(JNIEnv*, jobject, jint w, jint h, jint ax, jint ay) {
    if (gEngine) gEngine->requestResizeCanvas((int)w, (int)h, (int)ax, (int)ay);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeScaleSel(JNIEnv*, jobject, jint pw, jint ph) {
    if (gEngine) gEngine->requestScaleSel(pw, ph);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSnapshotDirty(JNIEnv*, jobject) {
    return (gEngine && gEngine->snapshotDirty()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeIsStrokeDown(JNIEnv*, jobject) {
    return (gEngine && gEngine->buttonDownNow()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativePreviewActive(JNIEnv*, jobject) {
    return (gEngine && gEngine->previewActiveNow()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeInputIdle(JNIEnv*, jobject, jint ms) {
    return (gEngine && gEngine->inputIdleMs((int)ms)) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSaveSnapshot(JNIEnv* env, jobject, jstring path) {
    if (!gEngine || !path) return;
    const char* p = env->GetStringUTFChars(path, nullptr);
    if (p) {
        gEngine->requestSaveSnapshot(p, true);
        env->ReleaseStringUTFChars(path, p);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSaveSnapshotAsync(JNIEnv* env, jobject, jstring path) {
    if (!gEngine || !path) return;
    const char* p = env->GetStringUTFChars(path, nullptr);
    if (p) {
        gEngine->requestSaveSnapshot(p, false);   // 自动保存: 不阻塞 UI, 写完原子 rename
        env->ReleaseStringUTFChars(path, p);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeForceSaveSnapshot(JNIEnv* env, jobject, jstring path) {
    if (!gEngine) return;
    const char* p = path ? env->GetStringUTFChars(path, nullptr) : nullptr;
    gEngine->requestSaveSnapshotForce(p ? p : "");
    if (p) env->ReleaseStringUTFChars(path, p);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeLoadSnapshot(JNIEnv* env, jobject, jstring path) {
    if (!gEngine || !path) return;   // 标签切换也要能随时载入
    const char* p = env->GetStringUTFChars(path, nullptr);
    if (p) {
        gEngine->requestLoadSnapshot(p);
        env->ReleaseStringUTFChars(path, p);
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeDebugScript(JNIEnv* env, jobject, jstring script, jstring logPath) {
    if (!gEngine || !script || !logPath) return JNI_FALSE;
    const char* sc = env->GetStringUTFChars(script, nullptr);
    const char* lp = env->GetStringUTFChars(logPath, nullptr);
    if (sc && lp) gEngine->debugScript(sc, lp);
    if (sc) env->ReleaseStringUTFChars(script, sc);
    if (lp) env->ReleaseStringUTFChars(logPath, lp);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSelRect(JNIEnv* env, jobject) {
    jintArray arr = env->NewIntArray(18);
    if (!arr) return nullptr;
    int v[18] = {0};
    if (gEngine) gEngine->selectionUiRect(v);
    env->SetIntArrayRegion(arr, 0, 18, v);
    return arr;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMeasUi(JNIEnv* env, jobject) {
    jintArray arr = env->NewIntArray(12);
    if (!arr) return nullptr;
    int v[12] = {0};
    if (gEngine) gEngine->measureUi(v);
    env->SetIntArrayRegion(arr, 0, 12, v);
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetRecord(JNIEnv* env, jobject, jint on, jstring path) {
    if (!gEngine || !path) return;
    const char* p = env->GetStringUTFChars(path, nullptr);
    if (p) {
        gEngine->requestSetRecord(on != 0, p);
        env->ReleaseStringUTFChars(path, p);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeResumeRecord(JNIEnv* env, jobject, jstring path, jint count, jint elapsedMs) {
    if (!gEngine || !path) return;
    const char* p = env->GetStringUTFChars(path, nullptr);
    if (p) {
        gEngine->requestResumeRecord(p, (int)count, (int)elapsedMs);
        env->ReleaseStringUTFChars(path, p);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeRecordUiEvent(JNIEnv* env, jobject, jint kind, jstring label) {
    if (!gEngine || !label) return;
    const char* p = env->GetStringUTFChars(label, nullptr);
    if (p) {
        gEngine->recordUiAction((int)kind, std::string(p));
        env->ReleaseStringUTFChars(label, p);
    }
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeFrameThumb(JNIEnv* env, jobject, jint frame, jint layer) {
    const int N = 48 * 48;
    jintArray arr = env->NewIntArray(N);
    if (!arr) return nullptr;
    static uint32_t buf[N];
    bool ok = false;
    if (gEngine) ok = gEngine->frameThumbApi((int)frame, (int)layer, buf, N);
    if (!ok) memset(buf, 0, sizeof buf);
    env->SetIntArrayRegion(arr, 0, N, (const jint*)buf);
    return arr;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeThumbRevision(JNIEnv*, jobject) {
    return gEngine ? (jint)gEngine->thumbRevision() : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeStructRevision(JNIEnv*, jobject) {
    return gEngine ? (jint)gEngine->structRevision() : 0;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeCompositeThumb(JNIEnv* env, jobject) {
    const int N = 48 * 48;
    jintArray arr = env->NewIntArray(N);
    if (!arr) return nullptr;
    static uint32_t buf[N];
    bool ok = false;
    if (gEngine) ok = gEngine->compositeThumbApi(buf, N);
    if (!ok) return nullptr;
    env->SetIntArrayRegion(arr, 0, N, (const jint*)buf);
    return arr;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeExportThumb(JNIEnv* env, jobject) {
    const int N = 384;   // 导出预览用的高分辨率合成缩略图(48² 放大太糊)
    jintArray arr = env->NewIntArray(N * N);
    if (!arr) return nullptr;
    static std::vector<uint32_t> buf;
    if (!gEngine) return nullptr;
    gEngine->makeCompositeThumbN(N, buf);
    if ((int)buf.size() < N * N) return nullptr;
    env->SetIntArrayRegion(arr, 0, N * N, (const jint*)buf.data());
    return arr;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeExportPreview(JNIEnv* env, jobject,
                                                           jint kind, jint cols, jint maxSide) {
    if (!gEngine) return nullptr;
    static std::vector<uint32_t> buf;
    int sw = 0, sh = 0, cw = 0, ch = 0, c = 0, nf = 0;
    // 返回 [sw,sh,cellW,cellH,cols,frames, ...ARGB]
    if (!gEngine->exportPreview((int)kind, (int)cols, (int)maxSide, buf,
                                &sw, &sh, &cw, &ch, &c, &nf))
        return nullptr;
    const int N = sw * sh;
    jintArray arr = env->NewIntArray(6 + N);
    if (!arr) return nullptr;
    const jint head[6] = {(jint)sw, (jint)sh, (jint)cw, (jint)ch, (jint)c, (jint)nf};
    env->SetIntArrayRegion(arr, 0, 6, head);
    if (N > 0) env->SetIntArrayRegion(arr, 6, N, (const jint*)buf.data());
    return arr;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeResizeThumb(JNIEnv* env, jobject) {
    const int N = 192;   // 调整画布预览用的高分辨率合成缩略图
    jintArray arr = env->NewIntArray(N * N);
    if (!arr) return nullptr;
    static std::vector<uint32_t> buf;
    if (!gEngine) return nullptr;
    gEngine->makeCompositeThumbN(N, buf);
    if ((int)buf.size() < N * N) return nullptr;
    env->SetIntArrayRegion(arr, 0, N * N, (const jint*)buf.data());
    return arr;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMinimapThumb(JNIEnv* env, jobject) {
    const int N = 192 * 192;
    jintArray arr = env->NewIntArray(N);
    if (!arr) return nullptr;
    static uint32_t buf[N];
    bool ok = false;
    if (gEngine) ok = gEngine->minimapThumbApi(buf, N);
    if (!ok) return nullptr;   // 还没生成: 让 Kotlin 回退到 48 时间轴缩略图
    env->SetIntArrayRegion(arr, 0, N, (const jint*)buf);
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetMinimapActive(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->requestSetMinimapActive(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMinimapViewport(JNIEnv* env, jobject, jfloatArray out) {
    if (!out || env->GetArrayLength(out) < 4) return;
    float v[4] = {0.f, 0.f, 1.f, 1.f};
    if (gEngine) gEngine->minimapViewportNormalized(v);
    env->SetFloatArrayRegion(out, 0, 4, v);
}

// 2.5D: 视口四边形(归一化, 8 float), 红线按旋转方向画
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMinimapViewportQuad(JNIEnv* env, jobject, jfloatArray out) {
    if (!out || env->GetArrayLength(out) < 8) return;
    float v[8] = {0.f, 0.f, 1.f, 0.f, 1.f, 1.f, 0.f, 1.f};
    if (gEngine) gEngine->minimapViewportQuad(v);
    env->SetFloatArrayRegion(out, 0, 8, v);
}

// 小地图旋转按钮: 2.5D 视角角增量
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeRotate25D(JNIEnv*, jobject, jfloat deltaDeg) {
    if (gEngine) gEngine->requestRotate25D(deltaDeg);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeViewRotate(JNIEnv*, jobject, jfloat deltaDeg) {
    if (gEngine) gEngine->requestViewRotate(deltaDeg);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeResetViewRot(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestResetViewRot();
}

// 小地图缩略图内容宽高比(2.5D 含层错位 pad; UI 用它铺满格子不拉伸)
extern "C" JNIEXPORT jfloat JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMinimapAspect(JNIEnv*, jobject) {
    return gEngine ? gEngine->minimapContentAspect() : 1.0f;
}

// 2.5D 手动旋转中: 自转要暂停, 松手后恢复
extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeIsYawDragging(JNIEnv*, jobject) {
    return (gEngine && gEngine->isYawDragging25()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMinimapPoint(JNIEnv* env, jobject, jfloat nx, jfloat ny, jfloatArray out) {
    if (!out || env->GetArrayLength(out) < 2) return;
    float v[2] = {nx, ny};
    if (gEngine) gEngine->minimapPointToCanvas(nx, ny, v);
    env->SetFloatArrayRegion(out, 0, 2, v);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeAnimateViewCenter(JNIEnv*, jobject, jfloat cx, jfloat cy, jint animate) {
    if (gEngine) gEngine->requestAnimateViewCenter(cx, cy, animate != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeReorderFrame(JNIEnv*, jobject, jint from, jint to) {
    if (gEngine) gEngine->requestReorderFrame((int)from, (int)to);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeReorderLayerFrame(JNIEnv*, jobject, jint layer, jint from, jint to) {
    if (gEngine) gEngine->requestReorderLayerFrame((int)layer, (int)from, (int)to);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSwapLayerFrames(JNIEnv*, jobject, jint layer, jint a, jint b) {
    if (gEngine) gEngine->requestSwapLayerFrames((int)layer, (int)a, (int)b);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetLoopRange(JNIEnv*, jobject, jint start, jint end) {
    if (gEngine) gEngine->requestSetLoopRange((int)start, (int)end);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSwapFrames(JNIEnv*, jobject, jint a, jint b) {
    if (gEngine) gEngine->requestSwapFrames((int)a, (int)b);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeReorderLayer(JNIEnv*, jobject, jint from, jint to) {
    if (gEngine) gEngine->requestReorderLayer((int)from, (int)to);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetPlayBrush(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->requestSetPlayBrush(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeAnimateViewState(JNIEnv*, jobject, jfloat z, jfloat px, jfloat py) {
    if (gEngine) gEngine->requestAnimateViewState(z, px, py);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeFrameOp(JNIEnv*, jobject, jint op, jint arg) {
    if (gEngine) gEngine->requestFrameOp((int)op, (int)arg);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeTimelineTick(JNIEnv*, jobject) {
    return gEngine ? gEngine->timelineTick() : -1LL;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetStretch(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->requestSetStretch(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetPerspective(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->requestSetPerspective(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSelReset(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestSelReset();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeQuickGrab(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestQuickGrab();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeCopySel(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestCopySel();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeDuplicateSel(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestDuplicateSel();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeDeleteSel(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestDeleteSel();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeConfirmSel(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestConfirmSel();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSelAdjust(JNIEnv*, jobject, jfloat h, jfloat s, jfloat b, jfloat a, jfloat blur, jboolean sepOn, jfloat sepY, jfloat sepOrbit, jfloat sepAngle, jboolean commit) {
    if (gEngine) gEngine->requestSelAdjust(h, s, b, a, blur, sepOn == JNI_TRUE, sepY, sepOrbit, sepAngle, commit == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSelStroke(JNIEnv*, jobject, jint mode, jint size, jint dir, jboolean outer, jfloat depth, jint color, jboolean commit) {
    if (gEngine) gEngine->requestSelStroke(mode, size, dir, outer == JNI_TRUE, depth, (uint32_t)color, commit == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSelGradient(JNIEnv* env, jobject,
        jint type, jfloat angleDeg, jint steps, jint dither,
        jintArray colors, jfloatArray positions, jboolean commit) {
    if (!gEngine) return;
    std::vector<uint32_t> cols;
    std::vector<float> pos;
    if (colors) {
        const jsize n = env->GetArrayLength(colors);
        if (n > 0) {
            cols.resize((size_t)n);
            env->GetIntArrayRegion(colors, 0, n, (jint*)cols.data());
        }
    }
    if (positions) {
        const jsize n = env->GetArrayLength(positions);
        if (n > 0) {
            pos.resize((size_t)n);
            env->GetFloatArrayRegion(positions, 0, n, pos.data());
        }
    }
    gEngine->requestSelGradient((int)type, (float)angleDeg, (int)steps, (int)dither,
                                cols, pos, commit == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSelRestore(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestSelRestore();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSelCancelPreview(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestSelCancelPreview();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeFloatToViewCenter(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestFloatToViewCenter();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetLayerProps(JNIEnv*, jobject,
        jint layer, jint mode, jint tw, jint th, jint ox, jint oy,
        jboolean showGrid, jint gridColor, jboolean indep, jint lockFrame, jint blend) {
    if (gEngine) gEngine->requestSetLayerProps(layer, mode, tw, th, ox, oy,
        showGrid == JNI_TRUE, (uint32_t)gridColor, indep == JNI_TRUE, lockFrame, blend);
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeLayerProps(JNIEnv* env, jobject) {
    std::vector<int> v = gEngine ? gEngine->layerPropsCopy() : std::vector<int>();
    jintArray arr = env->NewIntArray((jsize)v.size());
    if (arr && !v.empty()) env->SetIntArrayRegion(arr, 0, (jsize)v.size(), (const jint*)v.data());
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSet25D(JNIEnv*, jobject, jboolean on, jint depth, jint dir) {
    if (gEngine) gEngine->requestSet25D(on == JNI_TRUE, depth, dir);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeReset25DView(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestReset25DView();
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeGet25D(JNIEnv* env, jobject) {
    int st[3] = {0, 5, 0};
    if (gEngine) gEngine->mode25DState(st);
    jintArray arr = env->NewIntArray(3);
    if (arr) env->SetIntArrayRegion(arr, 0, 3, (const jint*)st);
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeCancelSel(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestCancelSel();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativePasteLastCut(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestPasteLastCut();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeRotateSel(JNIEnv*, jobject, jint quarter) {
    if (gEngine) gEngine->requestRotateSel(quarter);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeFlipSel(JNIEnv*, jobject, jint horizontal) {
    if (gEngine) gEngine->requestFlipSel(horizontal != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetMeasureFixed(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->requestMeasureFixed(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMeasureCenterStart(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestMeasureCenterStart();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMeasureSetStartPending(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestMeasureSetStartPending();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativePolyOp(JNIEnv*, jobject, jint op) {
    if (gEngine) gEngine->requestPolyOp((int)op);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeCancelShapePreview(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestCancelShapePreview();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeParkTabHistory(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestParkTabHistory();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetTabHistory(JNIEnv*, jobject, jint id) {
    if (gEngine) gEngine->requestSetTabHistory((int)id);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeDropTabHistory(JNIEnv*, jobject, jint id) {
    if (gEngine) gEngine->requestDropTabHistory((int)id);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetTextColor(JNIEnv*, jobject, jint rgb) {
    if (gEngine) gEngine->requestTextColor((uint32_t)rgb);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeImportTextImage(JNIEnv* env, jobject, jint w, jint h, jintArray px) {
    if (!gEngine || !px) return;
    const jsize n = env->GetArrayLength(px);
    if (n < w * h) return;
    std::vector<uint32_t> buf((size_t)w * h);
    jint* src = env->GetIntArrayElements(px, nullptr);
    if (!src) return;
    for (jsize i = 0; i < n && i < (jsize)buf.size(); i++) buf[(size_t)i] = (uint32_t)src[i];
    env->ReleaseIntArrayElements(px, src, JNI_ABORT);
    gEngine->setImportTextImage(w, h, buf);
}

// 只读项目快照头(含 PNS2 zlib 头段)拿画布尺寸: 加载项目时先建同尺寸标签(与模板一致)
static bool readSnapDims(const char* path, int* w, int* h, int* lc, int* count) {
    FILE* f = fopen(path, "rb");
    if (!f) return false;
    uint8_t hdr[28];
    size_t got = fread(hdr, 1, sizeof hdr, f);
    auto le32 = [](const uint8_t* p) {
        return (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
    };
    bool ok = false;
    if (got >= 12 && hdr[0] == 'P' && hdr[1] == 'N' && hdr[2] == 'S' && hdr[3] == '2') {
        uint32_t raw = le32(hdr + 4), csz = le32(hdr + 8);
        if (raw >= 28 && csz > 0 && csz < (700u << 20)) {
            fseek(f, 12, SEEK_SET);   // 压缩流从 PNS2 头(12字节)之后开始; 上面已多读了 16 字节
            z_stream z{};
            if (inflateInit(&z) == Z_OK) {
                std::vector<uint8_t> in(64 * 1024);
                uint8_t out[32];
                z.next_out = out; z.avail_out = sizeof out;
                size_t total = 0;
                while (total < csz && z.avail_out > 0) {
                    size_t want = std::min(in.size(), (size_t)csz - total);
                    size_t rd = fread(in.data(), 1, want, f);
                    if (!rd) break;
                    total += rd;
                    z.next_in = in.data(); z.avail_in = (uInt)rd;
                    while (z.avail_in > 0 && z.avail_out > 0) {
                        int r = inflate(&z, Z_NO_FLUSH);
                        if (r != Z_OK && r != Z_STREAM_END) break;
                        if (r == Z_STREAM_END) break;
                    }
                }
                inflateEnd(&z);
                if (z.avail_out == 0) {
                    uint32_t magic = le32(out), ver = le32(out + 4);
                    uint32_t ww = le32(out + 8), hh = le32(out + 12), l = le32(out + 16);
                    uint32_t cnt = le32(out + 24);
                    if (magic == 0x534E5058u && ver >= 1 && ver <= 7 && ww >= 1 && hh >= 1 &&
                        ww <= 32767 && hh <= 32767) {
                        *w = (int)ww; *h = (int)hh; *lc = (int)l;
                        if (count) *count = (int)cnt;
                        ok = true;
                    }
                }
            }
        }
    } else if (got >= 28) {
        uint32_t magic = le32(hdr), ver = le32(hdr + 4);
        uint32_t ww = le32(hdr + 8), hh = le32(hdr + 12), l = le32(hdr + 16);
        uint32_t cnt = le32(hdr + 24);
        if (magic == 0x534E5058u && ver >= 1 && ver <= 7 && ww >= 1 && hh >= 1 &&
            ww <= 32767 && hh <= 32767) {
            *w = (int)ww; *h = (int)hh; *lc = (int)l;
            if (count) *count = (int)cnt;
            ok = true;
        }
    }
    fclose(f);
    return ok;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSnapshotDims(JNIEnv* env, jobject, jstring jpath) {
    if (!jpath) return nullptr;
    jintArray arr = env->NewIntArray(4);
    if (!arr) return nullptr;
    jint v[4] = { 0, 0, 0, 0 };
    const char* p = env->GetStringUTFChars(jpath, nullptr);
    if (p) {
        int w = 0, h = 0, lc = 0, count = 0;
        if (readSnapDims(p, &w, &h, &lc, &count)) { v[0] = w; v[1] = h; v[2] = lc; v[3] = count; }
        env->ReleaseStringUTFChars(jpath, p);
    }
    env->SetIntArrayRegion(arr, 0, 4, v);
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeImportImage(JNIEnv* env, jobject, jint w, jint h,
                                                         jintArray px) {
    if (!gEngine || !px || w <= 0 || h <= 0) return;
    const jsize n = env->GetArrayLength(px);
    if (n < w * h) return;
    std::vector<uint32_t> buf((size_t)w * h);
    jint* src = env->GetIntArrayElements(px, nullptr);
    if (!src) return;
    for (jsize i = 0; i < n && i < (jsize)buf.size(); i++) buf[(size_t)i] = (uint32_t)src[i];
    env->ReleaseIntArrayElements(px, src, JNI_ABORT);
    gEngine->setImportRegion(0, 0, w, h, buf);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeReplaySetFrame(JNIEnv* env, jobject, jint w, jint h,
                                                            jintArray px) {
    if (!gEngine || !px || w <= 0 || h <= 0) return;
    const jsize n = env->GetArrayLength(px);
    if (n < w * h) return;
    std::vector<uint32_t> buf((size_t)w * h);
    jint* src = env->GetIntArrayElements(px, nullptr);
    if (!src) return;
    for (jsize i = 0; i < n && i < (jsize)buf.size(); i++) buf[(size_t)i] = (uint32_t)src[i];
    env->ReleaseIntArrayElements(px, src, JNI_ABORT);
    gEngine->setReplayFrame(w, h, buf.data());
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeReplayClear(JNIEnv*, jobject) {
    if (gEngine) gEngine->clearReplayFrame();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeImportRegion(JNIEnv* env, jobject, jint x, jint y,
                                                          jint w, jint h, jintArray px) {
    if (!gEngine || !px) return;
    const jsize n = env->GetArrayLength(px);
    if (n < w * h) return;
    std::vector<uint32_t> buf((size_t)w * h);
    jint* src = env->GetIntArrayElements(px, nullptr);
    if (!src) return;
    for (jsize i = 0; i < n && i < (jsize)buf.size(); i++) buf[(size_t)i] = (uint32_t)src[i];
    env->ReleaseIntArrayElements(px, src, JNI_ABORT);
    gEngine->setImportRegion(x, y, w, h, buf);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeImportSlices(JNIEnv* env, jobject, jint w, jint frameH,
                                                          jint layers, jint frames,
                                                          jobjectArray names, jintArray layerW,
                                                          jintArray layerH, jintArray px, jint depth) {
    if (!gEngine || !names || !layerW || !layerH || !px) return;
    if (w <= 0 || frameH <= 0 || layers <= 0 || frames <= 0) return;
    if (env->GetArrayLength(names) < layers ||
        env->GetArrayLength(layerW) < layers ||
        env->GetArrayLength(layerH) < layers) return;
    std::vector<std::string> nm((size_t)layers);
    for (int i = 0; i < layers; i++) {
        jstring s = (jstring)env->GetObjectArrayElement(names, i);
        if (s) {
            const char* cs = env->GetStringUTFChars(s, nullptr);
            if (cs) { nm[(size_t)i] = cs; env->ReleaseStringUTFChars(s, cs); }
            env->DeleteLocalRef(s);
        }
    }
    std::vector<int> lw((size_t)layers), lh((size_t)layers);
    env->GetIntArrayRegion(layerW, 0, layers, lw.data());
    env->GetIntArrayRegion(layerH, 0, layers, lh.data());
    const jsize n = env->GetArrayLength(px);
    std::vector<uint32_t> buf((size_t)n);
    env->GetIntArrayRegion(px, 0, n, (jint*)buf.data());
    gEngine->requestSliceImport(w, frameH, layers, frames, std::move(nm),
                                std::move(lw), std::move(lh), std::move(buf), (int)depth);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeImportSheet(JNIEnv* env, jobject, jint sheetW, jint sheetH,
                                                         jint cellW, jint cellH, jint cols, jint rows,
                                                         jint offX, jint offY,
                                                         jboolean cropFrames, jboolean framesAcross,
                                                         jboolean layered, jint depth, jintArray px) {
    if (!gEngine || !px) return;
    if (sheetW <= 0 || sheetH <= 0 || cellW <= 0 || cellH <= 0 || cols <= 0 || rows <= 0) return;
    const jsize n = env->GetArrayLength(px);
    if (n < (jlong)sheetW * sheetH) return;
    std::vector<uint32_t> buf((size_t)n);
    env->GetIntArrayRegion(px, 0, n, (jint*)buf.data());
    gEngine->requestSheetImport(sheetW, sheetH, cellW, cellH, cols, rows, offX, offY,
                                cropFrames == JNI_TRUE, framesAcross == JNI_TRUE,
                                layered == JNI_TRUE, depth, std::move(buf));
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeReadRegion(JNIEnv* env, jobject, jint x, jint y,
                                                        jint w, jint h) {
    if (!gEngine || w <= 0 || h <= 0) return nullptr;
    std::vector<uint32_t> px = gEngine->readRegion(x, y, w, h);
    if ((int)px.size() < w * h) return nullptr;
    jintArray arr = env->NewIntArray(w * h);
    if (!arr) return nullptr;
    env->SetIntArrayRegion(arr, 0, w * h, (const jint*)px.data());
    return arr;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeLastCutPixels(JNIEnv* env, jobject) {
    if (!gEngine) return nullptr;
    std::vector<uint32_t> px;
    int w = 0, h = 0;
    if (!gEngine->lastCutPixels(px, w, h)) return nullptr;
    if (w <= 0 || h <= 0 || px.size() < (size_t)w * h) return nullptr;
    const jsize n = (jsize)(2 + (size_t)w * h);
    jintArray arr = env->NewIntArray(n);
    if (!arr) return nullptr;
    std::vector<jint> buf((size_t)n);
    buf[0] = w; buf[1] = h;
    std::copy(px.begin(), px.begin() + (size_t)w * h, buf.begin() + 2);
    env->SetIntArrayRegion(arr, 0, n, buf.data());
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetPerfectLine(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->setPerfectLine(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetLeafWidth(JNIEnv*, jobject, jfloat w) {
    if (gEngine) gEngine->setLeafWidth(w);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetShapeRatio(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->setShapeRatio(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetAlphaLock(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->setAlphaLock(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetSelectionAlphaOverlay(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->setSelectionAlphaOverlay(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetSelHoldMs(JNIEnv*, jobject, jint ms) {
    if (gEngine) gEngine->setSelectionHoldMs((int)ms);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetSelMagnifier(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->setSelectionMagnifier(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetSelAutoGrab(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->setSelectionAutoGrab(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetShape(JNIEnv*, jobject, jint type, jint filled) {
    if (gEngine) gEngine->setShape((int)type, filled != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetPickMode(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->setPickMode(on);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeExportPng(JNIEnv* env, jobject, jstring jpath, jint scale) {
    endpix::Engine* eng = waitEngine(6000);
    if (!eng) return env->NewStringUTF("err no engine");
    const char* p = jpath ? env->GetStringUTFChars(jpath, nullptr) : nullptr;
    std::string r = eng->exportPngFile(p ? p : "", (int)scale);
    if (p) env->ReleaseStringUTFChars(jpath, p);
    return env->NewStringUTF(r.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeExportMode(JNIEnv* env, jobject, jstring jpath,
        jint kind, jint scale, jint cols, jint delayMs) {
    endpix::Engine* eng = waitEngine(6000);
    if (!eng) return env->NewStringUTF("err no engine");
    const char* p = jpath ? env->GetStringUTFChars(jpath, nullptr) : nullptr;
    std::string r = eng->exportModeFile(p ? p : "", (int)kind, (int)scale, (int)cols, (int)delayMs);
    if (p) env->ReleaseStringUTFChars(jpath, p);
    return env->NewStringUTF(r.c_str());
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeExportInfo(JNIEnv* env, jobject) {
    int st[7] = {0, 0, 1, 0, 0, 1, 1};
    if (gEngine) gEngine->exportInfo(st);
    jintArray arr = env->NewIntArray(7);
    if (arr) env->SetIntArrayRegion(arr, 0, 7, (const jint*)st);
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetExportSkipHidden(JNIEnv*, jobject, jboolean on) {
    // 选完保存位置后 Surface 可能正在重建, gEngine 短暂为 null: 必须 waitEngine, 不能直接读
    endpix::Engine* eng = waitEngine(6000);
    if (eng) eng->setExportSkipHidden(on == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetExportOverlayFA(JNIEnv*, jobject, jboolean framesAcross) {
    endpix::Engine* eng = waitEngine(6000);   // 同上: 导出线程可能早于引擎重建
    __android_log_print(ANDROID_LOG_INFO, "endpix", "JNI setExportOverlayFA %d engine=%p",
                        framesAcross == JNI_TRUE ? 1 : 0, (void*)eng);
    if (eng) eng->setExportOverlayFA(framesAcross == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetExportOverlayRev(JNIEnv*, jobject, jboolean rev) {
    endpix::Engine* eng = waitEngine(6000);
    __android_log_print(ANDROID_LOG_INFO, "endpix", "JNI setExportOverlayRev %d engine=%p",
                        rev == JNI_TRUE ? 1 : 0, (void*)eng);
    if (eng) eng->setExportOverlayRev(rev == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetExportLoopOnly(JNIEnv*, jobject, jboolean on) {
    endpix::Engine* eng = waitEngine(6000);
    __android_log_print(ANDROID_LOG_INFO, "endpix", "JNI setExportLoopOnly %d engine=%p",
                        on == JNI_TRUE ? 1 : 0, (void*)eng);
    if (eng) eng->setExportLoopOnly(on == JNI_TRUE);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeExportPsd(JNIEnv* env, jobject, jstring jpath) {
    endpix::Engine* eng = waitEngine(6000);
    if (!eng) return env->NewStringUTF("err no engine");
    const char* p = jpath ? env->GetStringUTFChars(jpath, nullptr) : nullptr;
    std::string r = eng->exportPsdFile(p ? p : "");
    if (p) env->ReleaseStringUTFChars(jpath, p);
    return env->NewStringUTF(r.c_str());
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeLevelsHistogram(JNIEnv* env, jobject, jint channel) {
    jintArray arr = env->NewIntArray(256);
    if (!arr) return nullptr;
    int h[256] = {};
    if (gEngine) gEngine->levelsHistogram((int)channel, h);
    env->SetIntArrayRegion(arr, 0, 256, h);
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetLevelsPreview(JNIEnv* env, jobject, jboolean on, jintArray luts) {
    if (!gEngine) return;
    if (!on || !luts || env->GetArrayLength(luts) < 1024) {
        gEngine->setLevelsPreview(false, nullptr);
        return;
    }
    jint tmp[1024];
    env->GetIntArrayRegion(luts, 0, 1024, tmp);
    gEngine->setLevelsPreview(true, tmp);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeApplyLevelsAll(JNIEnv* env, jobject, jintArray luts) {
    if (!gEngine || !luts || env->GetArrayLength(luts) < 1024) return;
    jint tmp[1024];
    env->GetIntArrayRegion(luts, 0, 1024, tmp);
    uint8_t out[4][256];
    for (int ch = 0; ch < 4; ch++)
        for (int v = 0; v < 256; v++)
            out[ch][v] = (uint8_t)std::max(0, std::min(255, (int)tmp[ch * 256 + v]));
    gEngine->requestApplyLevelsAll(out);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeApplyLevels(JNIEnv*, jobject,
        jint channel, jint black, jint white, jfloat gamma, jint outBlack, jint outWhite) {
    if (gEngine) gEngine->requestApplyLevels(channel, black, white, gamma, outBlack, outWhite);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetCanvasStyle(JNIEnv*, jobject, jint gw, jint gh, jint gcol,
                                                            jint gal, jint lw100, jint chk, jint ca, jint cb, jint bg) {
    if (gEngine) gEngine->setCanvasStyle((int)gw, (int)gh, (int)gcol, (int)gal, (int)lw100,
                                         (int)chk, (int)ca, (int)cb, (int)bg);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetPngCompress(JNIEnv*, jobject, jint mode) {
    if (gEngine) gEngine->setPngCompress((int)mode);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetMagnifier(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->setMagnifier(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetOverlay(JNIEnv*, jobject, jint chk, jint grid) {
    if (gEngine) gEngine->requestOverlay(chk != 0, grid != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeCrop(JNIEnv*, jobject) {
    if (gEngine) gEngine->cropToSelection();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeGradPreset(JNIEnv*, jobject, jint p) {
    if (gEngine) gEngine->requestGradPreset((int)p);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeGradApply(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestGradApply();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeGradCancel(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestGradCancel();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeGradRange(JNIEnv*, jobject, jint pct) {
    if (gEngine) gEngine->setGradRange((int)pct);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeGradAngle(JNIEnv*, jobject, jint deg) {
    if (gEngine) gEngine->setGradAngle((int)deg);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeGradPos(JNIEnv*, jobject, jint pct) {
    if (gEngine) gEngine->setGradPos((int)pct);
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeGradUi(JNIEnv* env, jobject) {
    jintArray arr = env->NewIntArray(7);
    if (!arr) return nullptr;
    int v[7] = {0};
    if (gEngine) gEngine->gradUi(v);
    env->SetIntArrayRegion(arr, 0, 7, v);
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeSetStress(JNIEnv*, jobject, jboolean on) {
    if (gEngine) gEngine->setStress(on == JNI_TRUE);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeStats(JNIEnv* env, jobject) {
    std::string s = gEngine ? gEngine->stats() : std::string("engine stopped");
    return env->NewStringUTF(s.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeCanvasBench(JNIEnv* env, jobject) {
    std::string s = endpix::runCanvasBench();
    return env->NewStringUTF(s.c_str());
}

// ================= 地图编辑器 =================
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetScene(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->requestMapScene(on != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapNew(JNIEnv*, jobject, jint w, jint h,
                                                     jint tw, jint th, jint layers) {
    if (gEngine) gEngine->requestMapNew(w, h, tw, th, layers);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetTileset(JNIEnv* env, jobject,
                                                           jint w, jint h, jint cols, jint rows,
                                                           jint margin, jint spacing,
                                                           jintArray argb, jbyteArray png, jboolean markDirty) {
    if (!gEngine) return;
    std::vector<uint32_t> px;
    if (argb) {
        const jsize n = env->GetArrayLength(argb);
        if (n > 0) {
            jint* p = env->GetIntArrayElements(argb, nullptr);
            if (p) {
                px.assign((uint32_t*)p, (uint32_t*)p + (size_t)n);
                env->ReleaseIntArrayElements(argb, p, JNI_ABORT);
            }
        }
    }
    std::vector<uint8_t> pb;
    if (png) {
        const jsize n = env->GetArrayLength(png);
        if (n > 0) {
            pb.resize((size_t)n);
            env->GetByteArrayRegion(png, 0, n, (jbyte*)pb.data());
        }
    }
    gEngine->requestMapSetTileset(w, h, cols, rows, margin, spacing,
                                  px.empty() ? nullptr : px.data(), px.size(),
                                  pb.empty() ? nullptr : pb.data(), pb.size(),
                                  markDirty == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetSymmetry(JNIEnv*, jobject,
        jint on, jint mode, jfloat angleDeg) {
    if (gEngine) gEngine->mapSetSymmetry(on != 0, (int)mode, (float)angleDeg);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetTool(JNIEnv*, jobject, jint tool) {
    if (gEngine) gEngine->mapSetTool((int)tool);
}

// 背景板: map=false 画布 / true 地图. argb 为 0xAARRGGBB.
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeBgSetImage(JNIEnv* env, jobject, jboolean map,
                                                        jint w, jint h, jintArray argb) {
    if (!gEngine || !argb || w <= 0 || h <= 0) return;
    const jsize n = env->GetArrayLength(argb);
    if ((long long)n < (long long)w * (long long)h) return;
    std::vector<uint32_t> px((size_t)w * (size_t)h);
    env->GetIntArrayRegion(argb, 0, n, reinterpret_cast<jint*>(px.data()));
    gEngine->requestBgImage(map == JNI_TRUE, (int)w, (int)h, px.data(), px.size());
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeBgSetParams(JNIEnv*, jobject, jboolean map,
                                                         jboolean on, jfloat x, jfloat y,
                                                         jfloat w, jfloat h, jfloat opacity) {
    if (!gEngine) return;
    gEngine->requestBgParams(map == JNI_TRUE, on == JNI_TRUE, x, y, w, h, opacity);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetTile(JNIEnv*, jobject, jint id) {
    if (gEngine) gEngine->mapSetTileId((uint32_t)(id < 0 ? 0 : id));
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetStamp(JNIEnv* env, jobject, jint w, jint h, jintArray ids) {
    if (!gEngine) return;
    std::vector<uint32_t> v;
    if (ids && w > 0 && h > 0) {
        const jsize n = env->GetArrayLength(ids);
        if (n == w * h) {
            std::vector<jint> tmp((size_t)n, 0);
            env->GetIntArrayRegion(ids, 0, n, tmp.data());
            v.resize((size_t)n);
            for (jsize i = 0; i < n; i++) v[(size_t)i] = (uint32_t)tmp[(size_t)i];
        }
    }
    gEngine->mapSetStamp((int)w, (int)h, std::move(v));
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetStampLayers(
        JNIEnv* env, jobject, jint w, jint h, jintArray layerIdx, jintArray flat) {
    if (!gEngine) return;
    std::vector<int> layers;
    std::vector<uint32_t> ids;
    if (layerIdx && flat && w > 0 && h > 0) {
        const jsize ln = env->GetArrayLength(layerIdx);
        const jsize fn = env->GetArrayLength(flat);
        const size_t cells = (size_t)w * (size_t)h;
        if (ln > 0 && (size_t)fn == cells * (size_t)ln) {
            std::vector<jint> lt((size_t)ln, 0);
            std::vector<jint> ft((size_t)fn, 0);
            env->GetIntArrayRegion(layerIdx, 0, ln, lt.data());
            env->GetIntArrayRegion(flat, 0, fn, ft.data());
            layers.resize((size_t)ln);
            ids.resize((size_t)fn);
            for (jsize i = 0; i < ln; i++) layers[(size_t)i] = (int)lt[(size_t)i];
            for (jsize i = 0; i < fn; i++) ids[(size_t)i] = (uint32_t)ft[(size_t)i];
        }
    }
    gEngine->mapSetStampLayers((int)w, (int)h, std::move(layers), std::move(ids));
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetBrushSize(JNIEnv*, jobject, jint size) {
    if (gEngine) gEngine->mapSetBrushSize((int)size);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetEraseSize(JNIEnv*, jobject, jint size) {
    if (gEngine) gEngine->mapSetEraseSize((int)size);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetShape(JNIEnv*, jobject, jint type, jint fill) {
    if (gEngine) gEngine->mapSetShape((int)type, (int)fill);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapShapeState(JNIEnv* env, jobject, jintArray out) {
    if (!gEngine || !out) return;
    int v[5] = {0, -1, -1, -1, -1};
    gEngine->mapShapeState(v);
    env->SetIntArrayRegion(out, 0, 5, v);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapMarqueeState(JNIEnv* env, jobject, jintArray out) {
    if (!gEngine || !out) return;
    const jsize cap = env->GetArrayLength(out);
    int v[6] = {0, 0, 0, 0, 0, gEngine->mapSelMode()};
    gEngine->mapMarqueeState(v);
    const int n = cap < 6 ? (int)cap : 6;
    if (n > 0) env->SetIntArrayRegion(out, 0, n, v);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetSelMode(JNIEnv*, jobject, jint mode) {
    if (gEngine) gEngine->mapSetSelMode((int)mode);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetSelAllLayers(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->mapSetSelAllLayers(on != 0);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSelPoints(JNIEnv* env, jobject, jintArray out) {
    if (!gEngine || !out) return 0;
    const jsize cap = env->GetArrayLength(out);
    if (cap < 3) return 0;
    std::vector<int> tmp((size_t)cap, 0);
    const int n = gEngine->mapSelPoints(tmp.data(), cap);
    env->SetIntArrayRegion(out, 0, cap, tmp.data());
    return n;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSelCapture(JNIEnv* env, jobject, jboolean cut) {
    if (!gEngine) return nullptr;
    std::vector<int32_t> out;
    if (!gEngine->mapSelCaptureSync(cut == JNI_TRUE, out) || out.size() < 2) return nullptr;
    jintArray arr = env->NewIntArray((jsize)out.size());
    if (!arr) return nullptr;
    env->SetIntArrayRegion(arr, 0, (jsize)out.size(), out.data());
    return arr;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSelDelete(JNIEnv*, jobject) {
    if (!gEngine) return JNI_FALSE;
    return gEngine->mapSelDeleteSync() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapCancelSelection(JNIEnv*, jobject) {
    if (gEngine) gEngine->mapClearSelection();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapPasteBegin(JNIEnv* env, jobject,
        jint w, jint h, jint ox, jint oy, jboolean allLayers, jintArray data) {
    if (!gEngine || !data || w <= 0 || h <= 0) return;
    const jsize n = env->GetArrayLength(data);
    if (n < 1) return;
    std::vector<int32_t> v((size_t)n);
    env->GetIntArrayRegion(data, 0, n, v.data());
    gEngine->mapSetPasteClip((int)w, (int)h, (int)ox, (int)oy,
                             allLayers == JNI_TRUE, v);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapPasteConfirm(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestMapPasteConfirm();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapPasteCancel(JNIEnv*, jobject) {
    if (gEngine) gEngine->mapCancelPaste();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapPasteState(JNIEnv* env, jobject, jintArray out) {
    if (!gEngine || !out) return;
    int v[3] = {0, -1, -1};
    gEngine->mapPasteState(v);
    const jsize cap = env->GetArrayLength(out);
    const int n = cap < 3 ? (int)cap : 3;
    if (n > 0) env->SetIntArrayRegion(out, 0, n, v);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetAutoTile(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->mapSetAutoTile((int)on);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetAutoMeta(JNIEnv* env, jobject, jintArray flat) {
    if (!gEngine || !flat) return;
    const jsize n = env->GetArrayLength(flat);
    if (n <= 0) return;
    std::vector<int> v((size_t)n);
    env->GetIntArrayRegion(flat, 0, n, v.data());
    std::vector<endpix::Engine::WangSetData> sets;
    int p = 0;
    const int setCount = v[p++];
    sets.reserve((size_t)std::max(0, setCount));
    for (int s = 0; s < setCount && p < n; s++) {
        const int tc = v[p++];
        endpix::Engine::WangSetData set;
        set.tiles.reserve((size_t)std::max(0, tc));
        for (int t = 0; t < tc && p + 9 <= n; t++) {
            endpix::Engine::WangTileRef ref{};
            ref.id = (uint32_t)v[p++];
            for (int i = 0; i < 8; i++) ref.w[i] = v[p++];
            set.tiles.push_back(ref);
        }
        sets.push_back(std::move(set));
    }
    gEngine->mapSetAutoMeta(std::move(sets));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapShapePoints(JNIEnv* env, jobject, jintArray out) {
    if (!gEngine || !out) return 0;
    const jsize cap = env->GetArrayLength(out);
    if (cap < 3) return 0;
    std::vector<int> tmp((size_t)cap, 0);
    const int n = gEngine->mapShapePoints(tmp.data(), cap);
    env->SetIntArrayRegion(out, 0, cap, tmp.data());
    return n;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapLayerOp(JNIEnv*, jobject, jint op, jint layer, jint value) {
    if (gEngine) gEngine->requestMapLayer((int)op, (int)layer, (int)value);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapFillRect(JNIEnv*, jobject, jint layer,
                                                         jint x0, jint y0, jint x1, jint y1, jint id) {
    if (gEngine) gEngine->requestMapFillRect((int)layer, (int)x0, (int)y0, (int)x1, (int)y1, (uint32_t)id);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapMoveTile(JNIEnv*, jobject, jint layer,
                                                         jint fx, jint fy, jint tx, jint ty) {
    if (gEngine) gEngine->requestMapMoveTile((int)layer, (int)fx, (int)fy, (int)tx, (int)ty);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapFloodFill(JNIEnv*, jobject, jint layer,
                                                          jint x, jint y, jint id) {
    if (gEngine) gEngine->requestMapFloodFill((int)layer, (int)x, (int)y, (uint32_t)id);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapApplyGrid(JNIEnv* env, jobject, jint layer, jintArray ids, jboolean autoTile) {
    if (!gEngine || !ids) return;
    const jsize len = env->GetArrayLength(ids);
    if (len <= 0) return;
    std::vector<uint32_t> v((size_t)len);
    std::vector<jint> tmp((size_t)len);
    env->GetIntArrayRegion(ids, 0, len, tmp.data());
    for (jsize i = 0; i < len; i++) v[(size_t)i] = (uint32_t)tmp[(size_t)i];
    gEngine->requestMapApplyGrid((int)layer, std::move(v), autoTile != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetScratchMode(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->requestMapScratchMode((int)on);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapResize(JNIEnv*, jobject, jint w, jint h, jint ax, jint ay) {
    if (gEngine) gEngine->requestMapResize((int)w, (int)h, (int)ax, (int)ay);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapScratchResize(JNIEnv*, jobject, jint w, jint h, jint ax, jint ay) {
    if (gEngine) gEngine->requestMapScratchResize((int)w, (int)h, (int)ax, (int)ay);
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapScratchGrid(JNIEnv* env, jobject) {
    if (!gEngine) return nullptr;
    int w = 0, h = 0;
    std::vector<int32_t> v;
    if (!gEngine->mapScratchGridSync(w, h, v) || v.empty()) return nullptr;
    jintArray out = env->NewIntArray((jsize)v.size());
    if (out) env->SetIntArrayRegion(out, 0, (jsize)v.size(), (const jint*)v.data());
    return out;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapScratchReset(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestMapScratchReset();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapScratchApply(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestMapScratchApply();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapScratchClear(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestMapScratchClear();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapClearContent(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestMapClearContent();
}

// 平铺化 13 块自动衔接模板: flat = [count, (cols, rows, id[cols*rows])...]
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetTilingMeta(JNIEnv* env, jobject, jintArray flat) {
    if (!gEngine) return;
    std::vector<endpix::Engine::TilingTemplate> tpls;
    if (flat) {
        const jsize n = env->GetArrayLength(flat);
        if (n > 0) {
            std::vector<jint> v((size_t)n, 0);
            env->GetIntArrayRegion(flat, 0, n, v.data());
            int p = 0;
            const int count = v[p++];
            if (count > 0 && count <= 4096) tpls.reserve((size_t)count);
            for (int i = 0; i < count && p + 2 <= n; i++) {
                const int cols = v[p++];
                const int rows = v[p++];
                if (cols <= 0 || rows <= 0 || cols > 64 || rows > 64) break;
                const int cnt = cols * rows;
                if (p + cnt > n) break;
                endpix::Engine::TilingTemplate t;
                t.cols = cols; t.rows = rows;
                t.ids.resize((size_t)cnt);
                for (int k = 0; k < cnt; k++)
                    t.ids[(size_t)k] = (uint32_t)std::max(0, v[p++]);
                tpls.push_back(std::move(t));
            }
        }
    }
    gEngine->mapSetTilingMeta(std::move(tpls));
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetTilingMapConfigs(JNIEnv* env, jobject, jintArray flat) {
    if (!gEngine || !flat) return;
    const jsize n = env->GetArrayLength(flat);
    if (n <= 0) return;
    std::vector<int> v((size_t)n, 0);
    env->GetIntArrayRegion(flat, 0, n, (jint*)v.data());
    gEngine->mapSetTilingMapConfigs(std::move(v));
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetTilingInner(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->mapSetTilingInner((int)on);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapTilingApply(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestMapTilingApply();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapTilingRepairLayer(JNIEnv*, jobject, jint layer) {
    if (gEngine) gEngine->requestMapTilingRepair((int)layer);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapTilingProbe(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestMapTilingProbe();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetTilingForced(JNIEnv*, jobject, jint idx) {
    if (gEngine) gEngine->mapSetTilingForced((int)idx);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetTilingMarks(JNIEnv*, jobject, jint on) {
    if (gEngine) gEngine->mapSetTilingMarksEnabled((int)on);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetTilingRoleMask(JNIEnv*, jobject, jint mask) {
    if (gEngine) gEngine->mapSetTilingRoleMask((uint32_t)mask);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetTilingMarkerAtlas(JNIEnv* env, jobject,
                                                                     jint w, jint h, jintArray argb) {
    if (!gEngine || !argb || w <= 0 || h <= 0) return;
    const jsize n = env->GetArrayLength(argb);
    if (n < w * h) return;
    std::vector<uint32_t> px((size_t)w * (size_t)h);
    env->GetIntArrayRegion(argb, 0, w * h, (jint*)px.data());
    gEngine->mapSetMarkerAtlas((int)w, (int)h, px.data(), px.size());
}

// 平铺化草稿地图持久化(独立文件)
extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapScratchDirty(JNIEnv*, jobject) {
    return (gEngine && gEngine->mapScratchDirty()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapScratchSave(JNIEnv* env, jobject, jstring path) {
    if (!gEngine || !path) return JNI_FALSE;
    const char* p = env->GetStringUTFChars(path, nullptr);
    const bool ok = p ? gEngine->mapScratchSaveSync(std::string(p)) : false;
    if (p) env->ReleaseStringUTFChars(path, p);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapScratchLoad(JNIEnv* env, jobject, jstring path) {
    if (!gEngine || !path) return JNI_FALSE;
    const char* p = env->GetStringUTFChars(path, nullptr);
    const bool ok = p ? gEngine->mapScratchLoadSync(std::string(p)) : false;
    if (p) env->ReleaseStringUTFChars(path, p);
    return ok ? JNI_TRUE : JNI_FALSE;
}

// 组装块分层叠加显示: 活动层下方/上方的只读 EPS 层路径数组(按 bottom->top 顺序)
static std::vector<std::string> jniStringArrayToVec(JNIEnv* env, jobjectArray arr) {
    std::vector<std::string> out;
    if (!arr) return out;
    const jsize n = env->GetArrayLength(arr);
    out.reserve((size_t)std::max(0, (int)n));
    for (jsize i = 0; i < n; i++) {
        jstring s = (jstring)env->GetObjectArrayElement(arr, i);
        if (!s) continue;
        const char* p = env->GetStringUTFChars(s, nullptr);
        if (p) {
            out.emplace_back(p);
            env->ReleaseStringUTFChars(s, p);
        }
        env->DeleteLocalRef(s);
    }
    return out;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetAssembleOverlays(
        JNIEnv* env, jobject, jobjectArray below, jobjectArray above) {
    if (!gEngine) return JNI_FALSE;
    auto vb = jniStringArrayToVec(env, below);
    auto va = jniStringArrayToVec(env, above);
    const bool ok = gEngine->mapSetAssembleOverlaysSync(std::move(vb), std::move(va));
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetLayerViewMode(JNIEnv*, jobject, jint mode) {
    if (gEngine) gEngine->mapSetLayerViewMode((int)mode);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetTilingMode(JNIEnv*, jobject, jint mode) {
    if (gEngine) gEngine->mapSetTilingMode((int)mode);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapTilingActive(JNIEnv*, jobject) {
    return gEngine ? (jint)gEngine->mapTilingActive() : (jint)-1;
}

// 地图 AUTO 标记: 具备平铺对象的瓦片 id 集合 + 查询可见格(扁平 [count,x,y,...])
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetAutoMarkIds(JNIEnv* env, jobject, jintArray ids) {
    if (!gEngine) return;
    std::vector<uint32_t> v;
    if (ids) {
        const jsize n = env->GetArrayLength(ids);
        if (n > 0) {
            std::vector<jint> tmp((size_t)n, 0);
            env->GetIntArrayRegion(ids, 0, n, tmp.data());
            v.resize((size_t)n);
            for (jsize i = 0; i < n; i++)
                v[(size_t)i] = (uint32_t)std::max(0, tmp[(size_t)i]);
        }
    }
    gEngine->mapSetAutoMarkIds(std::move(v));
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapAutoCells(JNIEnv* env, jobject) {
    if (!gEngine) return nullptr;
    std::vector<int> v = gEngine->mapAutoCells();
    jintArray arr = env->NewIntArray((jsize)v.size());
    if (arr && !v.empty()) env->SetIntArrayRegion(arr, 0, (jsize)v.size(), v.data());
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetGrid(JNIEnv* env, jobject, jint layer, jintArray ids) {
    if (!gEngine || !ids) return;
    const jsize n = env->GetArrayLength(ids);
    if (n <= 0) return;
    std::vector<uint32_t> v((size_t)n);
    env->GetIntArrayRegion(ids, 0, n, reinterpret_cast<jint*>(v.data()));
    gEngine->requestMapSetGrid((int)layer, std::move(v));
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapRemapColumns(JNIEnv*, jobject,
                                                             jint oldCols, jint oldRows, jint newCols) {
    if (gEngine) gEngine->requestMapRemapColumns((int)oldCols, (int)oldRows, (int)newCols);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetFillRects(JNIEnv* env, jobject, jintArray rects) {
    if (!gEngine) return;
    std::vector<int> v;
    if (rects) {
        const jsize n = env->GetArrayLength(rects);
        if (n > 0) {
            v.resize((size_t)n);
            env->GetIntArrayRegion(rects, 0, n, v.data());
        }
    }
    gEngine->requestMapSetFillRects(std::move(v));
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapClearTiles(JNIEnv* env, jobject, jintArray ids) {
    if (!gEngine || !ids) return;
    const jsize n = env->GetArrayLength(ids);
    if (n <= 0) return;
    std::vector<uint32_t> v((size_t)n);
    env->GetIntArrayRegion(ids, 0, n, reinterpret_cast<jint*>(v.data()));
    gEngine->requestMapClearTiles(std::move(v));
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapUndo(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestMapUndo();
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapRedo(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestMapRedo();
}

static std::string jstr(JNIEnv* env, jstring js) {
    if (!js) return {};
    const char* p = env->GetStringUTFChars(js, nullptr);
    std::string s = p ? p : "";
    if (p) env->ReleaseStringUTFChars(js, p);
    return s;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapClearHistory(JNIEnv*, jobject) {
    if (gEngine) gEngine->requestMapClearHistory();
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapLayerAdd(JNIEnv*, jobject, jint type) {
    if (gEngine) gEngine->requestMapLayerAdd((int)type);
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapLayerRemove(JNIEnv*, jobject, jint layer) {
    if (gEngine) gEngine->requestMapLayerRemove((int)layer);
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapLayerMove(JNIEnv*, jobject, jint from, jint to) {
    if (gEngine) gEngine->requestMapLayerMove((int)from, (int)to);
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapLayerName(JNIEnv* env, jobject, jint layer, jstring name) {
    if (gEngine) gEngine->requestMapLayerName((int)layer, jstr(env, name));
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapLayerOpacityCommit(JNIEnv*, jobject, jint layer, jfloat oldOp, jfloat newOp) {
    if (gEngine) gEngine->requestMapLayerOpacityCommit((int)layer, (float)oldOp, (float)newOp);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapLayerOpacity(JNIEnv*, jobject, jint layer, jfloat op) {
    if (gEngine) gEngine->requestMapLayerOpacity((int)layer, (float)op);
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapObjectAdd(JNIEnv* env, jobject, jint layer,
        jint x, jint y, jint w, jint h, jstring name, jstring type, jstring props) {
    if (gEngine) gEngine->requestMapObjectAdd((int)layer, (int)x, (int)y, (int)w, (int)h,
        jstr(env, name), jstr(env, type), jstr(env, props));
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapObjectUpdate(JNIEnv* env, jobject, jint layer,
        jint id, jint x, jint y, jint w, jint h, jstring name, jstring type, jstring props) {
    if (gEngine) gEngine->requestMapObjectUpdate((int)layer, (int)id, (int)x, (int)y, (int)w, (int)h,
        jstr(env, name), jstr(env, type), jstr(env, props));
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapObjectRemove(JNIEnv*, jobject, jint layer, jint id) {
    if (gEngine) gEngine->requestMapObjectRemove((int)layer, (int)id);
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapObjectSelect(JNIEnv*, jobject, jint layer, jint id) {
    if (gEngine) gEngine->requestMapObjectSelect((int)layer, (int)id);
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetTriggerLock(JNIEnv*, jobject, jint layer, jint id) {
    if (gEngine) gEngine->requestMapTriggerLock((int)layer, (int)id);
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapTilePropSet(JNIEnv* env, jobject, jint id,
        jint flags, jstring name, jstring tags) {
    if (gEngine) gEngine->requestMapTilePropSet((uint32_t)id, (int)flags,
        jstr(env, name), jstr(env, tags));
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapTilePropRemove(JNIEnv*, jobject, jint id) {
    if (gEngine) gEngine->requestMapTilePropRemove((uint32_t)id);
}
extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSaveHistoryAsync(JNIEnv* env, jobject, jstring path) {
    if (!gEngine || !path) return;
    const char* c = env->GetStringUTFChars(path, nullptr);
    std::string s = c ? c : "";
    if (c) env->ReleaseStringUTFChars(path, c);
    gEngine->requestMapSaveHistory(std::move(s));
}
extern "C" JNIEXPORT jstring JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapLayerProps(JNIEnv* env, jobject) {
    if (!gEngine) return nullptr;
    std::string s = gEngine->mapLayerProps();
    return env->NewStringUTF(s.c_str());
}
extern "C" JNIEXPORT jstring JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSelectedObject(JNIEnv* env, jobject) {
    if (!gEngine) return nullptr;
    std::string s = gEngine->mapSelectedObject();
    return env->NewStringUTF(s.c_str());
}
extern "C" JNIEXPORT jstring JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapObjects(JNIEnv* env, jobject) {
    if (!gEngine) return nullptr;
    std::string s = gEngine->mapObjects();
    return env->NewStringUTF(s.c_str());
}
extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapObjRev(JNIEnv*, jobject) {
    return gEngine ? gEngine->mapObjsRev() : 0;
}
extern "C" JNIEXPORT jstring JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapTileProp(JNIEnv* env, jobject, jint id) {
    if (!gEngine) return nullptr;
    std::string s = gEngine->mapTilePropSync((uint32_t)id);
    return env->NewStringUTF(s.c_str());
}
extern "C" JNIEXPORT jstring JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapTilePropsAll(JNIEnv* env, jobject) {
    if (!gEngine) return nullptr;
    std::string s = gEngine->mapTilePropsSync();
    return env->NewStringUTF(s.c_str());
}
extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSelectedObjId(JNIEnv*, jobject) {
    return gEngine ? gEngine->mapSelectedObjId() : 0;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapThumbnail(JNIEnv* env, jobject, jint maxSide) {
    if (!gEngine) return nullptr;
    std::vector<uint32_t> px;
    int w = 0, h = 0;
    if (!gEngine->mapThumbnailSync((int)maxSide, px, w, h) || w <= 0 || h <= 0) return nullptr;
    jintArray arr = env->NewIntArray((jsize)px.size() + 2);
    if (!arr) return nullptr;
    std::vector<jint> tmp(px.size() + 2);
    tmp[0] = w;
    tmp[1] = h;
    for (size_t i = 0; i < px.size(); i++) tmp[i + 2] = (jint)px[i];
    env->SetIntArrayRegion(arr, 0, (jsize)tmp.size(), tmp.data());
    return arr;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapMinimapBase(JNIEnv* env, jobject,
        jint maxSide, jint baseLayer, jint itemsLayer) {
    if (!gEngine) return nullptr;
    std::vector<uint32_t> px;
    int w = 0, h = 0;
    if (!gEngine->mapMinimapBaseSync((int)maxSide, (int)baseLayer, (int)itemsLayer, px, w, h) ||
        w <= 0 || h <= 0) return nullptr;
    jintArray arr = env->NewIntArray((jsize)px.size() + 2);
    if (!arr) return nullptr;
    std::vector<jint> tmp(px.size() + 2);
    tmp[0] = w;
    tmp[1] = h;
    for (size_t i = 0; i < px.size(); i++) tmp[i + 2] = (jint)px[i];
    env->SetIntArrayRegion(arr, 0, (jsize)tmp.size(), tmp.data());
    return arr;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapFindTilesInLayer(JNIEnv* env, jobject,
        jint layer, jintArray ids) {
    if (!gEngine || !ids) return nullptr;
    const jsize n = env->GetArrayLength(ids);
    std::vector<jint> tmp((size_t)n);
    if (n > 0) env->GetIntArrayRegion(ids, 0, n, tmp.data());
    std::vector<uint32_t> want;
    want.reserve((size_t)n);
    for (jint v : tmp) if (v > 0) want.push_back((uint32_t)v);
    std::vector<int32_t> out;
    if (!gEngine->mapFindTilesSync((int)layer, want, out) || out.empty()) return nullptr;
    jintArray arr = env->NewIntArray((jsize)out.size());
    if (!arr) return nullptr;
    env->SetIntArrayRegion(arr, 0, (jsize)out.size(), out.data());
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapUnitSpritePut(JNIEnv* env, jobject,
        jint id, jint w, jint h, jintArray argb) {
    if (!gEngine || !argb || id <= 0 || w <= 0 || h <= 0) return;
    const jsize n = env->GetArrayLength(argb);
    if ((int64_t)n < (int64_t)w * (int64_t)h) return;
    std::vector<uint32_t> px((size_t)n);
    env->GetIntArrayRegion(argb, 0, n, reinterpret_cast<jint*>(px.data()));
    gEngine->mapUnitPutSprite((int)id, (int)w, (int)h, px);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapUnitOverlaySet(JNIEnv* env, jobject,
        jintArray ints, jfloatArray floats) {
    if (!gEngine || !ints || !floats) return;
    const jsize ni = env->GetArrayLength(ints);
    const jsize nf = env->GetArrayLength(floats);
    const int count = (int)(ni / 17);
    if (nf < 1 + count * 5) return;
    std::vector<jint> iv((size_t)ni);
    if (ni > 0) env->GetIntArrayRegion(ints, 0, ni, iv.data());
    std::vector<jfloat> fv((size_t)nf);
    env->GetFloatArrayRegion(floats, 0, nf, fv.data());
    std::vector<endpix::MapUnitInst> insts;
    insts.reserve((size_t)count);
    for (int i = 0; i < count; i++) {
        const jint* p = &iv[(size_t)i * 17];
        endpix::MapUnitInst u;
        u.spriteId = (int)p[0];
        u.teamColor = (uint32_t)p[1];
        u.flags = (uint32_t)p[2];
        u.tileW = (int)p[3];
        u.tileH = (int)p[4];
        u.imgW = (int)p[5];
        u.imgH = (int)p[6];
        for (int j = 0; j < 4; j++) {
            u.foot[j] = (int)p[7 + j];
            u.cf[j] = (int)p[11 + j];
        }
        u.radius = (int)p[15];
        u.range = (int)p[16];
        const jfloat* f = &fv[(size_t)1 + (size_t)i * 5];
        u.cellX = f[0]; u.cellY = f[1];
        u.spawnX = f[2]; u.spawnY = f[3];
        u.alpha = f[4];
        insts.push_back(u);
    }
    gEngine->mapUnitSetInstances(std::move(insts), fv[0]);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapUnitReset(JNIEnv*, jobject) {
    if (gEngine) gEngine->mapUnitReset();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapUnitEpoch(JNIEnv*, jobject) {
    return (jint)gEngineEpoch.load(std::memory_order_acquire);
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapGroundFill(JNIEnv* env, jobject) {
    jint v[5] = {-1, 0, 0, -1, -1};
    if (gEngine) gEngine->mapGroundFillInfo(v);
    jintArray arr = env->NewIntArray(5);
    if (arr) env->SetIntArrayRegion(arr, 0, 5, v);
    return arr;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapGroundFillSync(JNIEnv* env, jobject) {
    jint v[5] = {-1, 0, 0, -1, -1};
    if (gEngine) {
        int tmp[5] = {-1, 0, 0, -1, -1};
        if (gEngine->mapGroundFillSync(tmp)) {
            for (int i = 0; i < 5; i++) v[i] = (jint)tmp[i];
        }
    }
    jintArray arr = env->NewIntArray(5);
    if (arr) env->SetIntArrayRegion(arr, 0, 5, v);
    return arr;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapGroundRegions(JNIEnv* env, jobject) {
    if (!gEngine) return nullptr;
    std::vector<int32_t> v;
    if (!gEngine->mapGroundRegionsSync(v)) return nullptr;
    jintArray arr = env->NewIntArray((jsize)v.size());
    if (arr && !v.empty()) env->SetIntArrayRegion(arr, 0, (jsize)v.size(), (const jint*)v.data());
    return arr;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapGroundRuns(JNIEnv* env, jobject) {
    if (!gEngine) return nullptr;
    std::vector<int32_t> v;
    if (!gEngine->mapGroundRunsSync(v)) return nullptr;
    jintArray arr = env->NewIntArray((jsize)v.size());
    if (arr && !v.empty()) env->SetIntArrayRegion(arr, 0, (jsize)v.size(), (const jint*)v.data());
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapAnimateView(JNIEnv*, jobject,
                                                             jfloat z, jfloat panX, jfloat panY) {
    if (gEngine) gEngine->requestMapAnimateView((float)z, (float)panX, (float)panY);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapView(JNIEnv* env, jobject) {
    if (!gEngine) return nullptr;
    float v[7] = {1.f, 0.f, 0.f, 0.f, 0.f, 0.f, 0.f};
    gEngine->mapViewInfo(v);
    jfloatArray arr = env->NewFloatArray(7);
    if (arr) env->SetFloatArrayRegion(arr, 0, 7, v);
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapCenterOn(JNIEnv*, jobject,
                                                          jfloat x, jfloat y, jint animate) {
    if (gEngine) gEngine->requestMapCenterOn((float)x, (float)y, animate != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSetView(JNIEnv*, jobject,
                                                        jfloat z, jfloat panX, jfloat panY) {
    if (gEngine) gEngine->requestMapSetView((float)z, (float)panX, (float)panY);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapThumbRev(JNIEnv*, jobject) {
    return gEngine ? (jint)gEngine->mapThumbRev() : 0;
}

extern "C" JNIEXPORT void JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapStyle(JNIEnv*, jobject,
                                                      jint bg, jboolean borderOn, jint bc,
                                                      jboolean chkOn, jint chkCell,
                                                      jint chkA, jint chkB,
                                                      jboolean gridOn, jboolean gridCustomOn,
                                                      jint gridCell, jint gridColor,
                                                      jfloat gridAlpha, jfloat gridLineW) {
    if (gEngine) gEngine->requestMapStyle((uint32_t)bg, borderOn != JNI_FALSE, (uint32_t)bc,
                                          chkOn != JNI_FALSE, (int)chkCell,
                                          (uint32_t)chkA, (uint32_t)chkB,
                                          gridOn != JNI_FALSE, gridCustomOn != JNI_FALSE,
                                          (int)gridCell, (uint32_t)gridColor,
                                          (float)gridAlpha, (float)gridLineW);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSave(JNIEnv* env, jobject, jstring jpath) {
    if (!gEngine || !jpath) return JNI_FALSE;
    const char* p = env->GetStringUTFChars(jpath, nullptr);
    std::string path = p ? p : "";
    if (p) env->ReleaseStringUTFChars(jpath, p);
    return gEngine->mapSaveSync(path) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapExportTmx(JNIEnv* env, jobject, jstring jpath) {
    if (!gEngine || !jpath) return JNI_FALSE;
    const char* p = env->GetStringUTFChars(jpath, nullptr);
    std::string path = p ? p : "";
    if (p) env->ReleaseStringUTFChars(jpath, p);
    return gEngine->mapExportTmxSync(path) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapLoad(JNIEnv* env, jobject, jstring jpath) {
    if (!gEngine || !jpath) return JNI_FALSE;
    const char* p = env->GetStringUTFChars(jpath, nullptr);
    std::string path = p ? p : "";
    if (p) env->ReleaseStringUTFChars(jpath, p);
    return gEngine->mapLoadSync(path) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSaveHistory(JNIEnv* env, jobject, jstring jpath) {
    if (!gEngine || !jpath) return JNI_FALSE;
    const char* p = env->GetStringUTFChars(jpath, nullptr);
    std::string path = p ? p : "";
    if (p) env->ReleaseStringUTFChars(jpath, p);
    return gEngine->mapSaveHistorySync(path) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSaveWithHistory(JNIEnv* env, jobject, jstring jpath) {
    if (!gEngine || !jpath) return JNI_FALSE;
    const char* p = env->GetStringUTFChars(jpath, nullptr);
    std::string path = p ? p : "";
    if (p) env->ReleaseStringUTFChars(jpath, p);
    return gEngine->mapSaveWithHistorySync(path) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapHistSelfTest(JNIEnv* env, jobject, jstring jbase) {
    if (!jbase) return env->NewStringUTF("err no path");
    const char* p = env->GetStringUTFChars(jbase, nullptr);
    std::string base = p ? p : "";
    if (p) env->ReleaseStringUTFChars(jbase, p);
    std::string res = runHistSelfTest(base);
    return env->NewStringUTF(res.c_str());
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapAtlasPng(JNIEnv* env, jobject) {
    if (!gEngine) return env->NewByteArray(0);
    std::vector<uint8_t> png = gEngine->mapAtlasPngSync();
    jbyteArray out = env->NewByteArray((jsize)png.size());
    if (out && !png.empty()) env->SetByteArrayRegion(out, 0, (jsize)png.size(), (jbyte*)png.data());
    return out;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapFileAtlasPng(JNIEnv* env, jobject, jstring jpath) {
    if (!jpath) return env->NewByteArray(0);
    const char* p = env->GetStringUTFChars(jpath, nullptr);
    std::string path = p ? p : "";
    if (p) env->ReleaseStringUTFChars(jpath, p);
    endpix::MapDoc d;
    if (path.empty() || !d.load(path) || d.atlasPng.empty()) return env->NewByteArray(0);
    jbyteArray out = env->NewByteArray((jsize)d.atlasPng.size());
    if (out) env->SetByteArrayRegion(out, 0, (jsize)d.atlasPng.size(), (jbyte*)d.atlasPng.data());
    return out;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapFileTilesetInfo(JNIEnv* env, jobject, jstring jpath) {
    jint v[10] = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
    if (jpath) {
        const char* p = env->GetStringUTFChars(jpath, nullptr);
        std::string path = p ? p : "";
        if (p) env->ReleaseStringUTFChars(jpath, p);
        if (!path.empty()) {
            endpix::MapDoc d;
            if (d.load(path)) {
                v[0] = (jint)d.tsW; v[1] = (jint)d.tsH;
                v[2] = (jint)d.tsCols; v[3] = (jint)d.tsRows;
                v[4] = (jint)d.tsMargin; v[5] = (jint)d.tsSpacing;
                v[6] = (jint)d.tileW; v[7] = (jint)d.tileH;
                v[8] = (jint)d.wTiles; v[9] = (jint)d.hTiles;
            }
        }
    }
    jintArray arr = env->NewIntArray(10);
    if (arr) env->SetIntArrayRegion(arr, 0, 10, v);
    return arr;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapFileReplaceAtlas(JNIEnv* env, jobject,
        jstring jpath, jint w, jint h, jint cols, jint rows, jint margin, jint spacing,
        jintArray argb, jbyteArray png, jintArray oldIds, jintArray newIds) {
    if (!jpath || !argb || !png) return JNI_FALSE;
    const char* p = env->GetStringUTFChars(jpath, nullptr);
    std::string path = p ? p : "";
    if (p) env->ReleaseStringUTFChars(jpath, p);
    if (path.empty()) return JNI_FALSE;
    endpix::MapDoc d;
    if (!d.load(path)) return JNI_FALSE;
    std::vector<uint32_t> px;
    const jsize n = env->GetArrayLength(argb);
    if (n > 0) {
        px.resize((size_t)n);
        env->GetIntArrayRegion(argb, 0, n, (jint*)px.data());
    }
    std::vector<uint8_t> pb;
    const jsize pn = env->GetArrayLength(png);
    if (pn > 0) {
        pb.resize((size_t)pn);
        env->GetByteArrayRegion(png, 0, pn, (jbyte*)pb.data());
    }
    std::unordered_map<uint32_t, uint32_t> remap;
    if (oldIds && newIds) {
        const jsize on = env->GetArrayLength(oldIds);
        const jsize nn = env->GetArrayLength(newIds);
        if (on > 0 && on == nn) {
            std::vector<jint> ov((size_t)on), nv((size_t)nn);
            env->GetIntArrayRegion(oldIds, 0, on, ov.data());
            env->GetIntArrayRegion(newIds, 0, nn, nv.data());
            for (jsize i = 0; i < on; i++) {
                if (ov[(size_t)i] > 0 && nv[(size_t)i] > 0 &&
                    ov[(size_t)i] != nv[(size_t)i]) {
                    remap[(uint32_t)ov[(size_t)i]] = (uint32_t)nv[(size_t)i];
                }
            }
        }
    }
    d.setTileset(w, h, cols, rows, margin, spacing,
                 px.empty() ? nullptr : px.data(), px.size(),
                 pb.empty() ? nullptr : pb.data(), pb.size());
    if (!remap.empty()) {
        for (auto& lay : d.layers) {
            for (auto& kv : lay.chunks) {
                for (auto& v : kv.second) {
                    auto it = remap.find(v);
                    if (it != remap.end()) v = it->second;
                }
            }
        }
        std::unordered_map<uint32_t, endpix::MapDoc::TileProp> np;
        for (auto& kv : d.tileProps) {
            auto it = remap.find(kv.first);
            np[it != remap.end() ? it->second : kv.first] = kv.second;
        }
        d.tileProps.swap(np);
        d.rev++;   // 瓦片 id 已变化: 旧撤销历史不再适用, rev 递增使 .hist 自动失效
    }
    return d.save(path) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapDirty(JNIEnv*, jobject) {
    return (gEngine && gEngine->mapUnsaved()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapPicked(JNIEnv*, jobject) {
    return gEngine ? (jint)gEngine->mapPickedTile() : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapPickTile(JNIEnv*, jobject, jfloat sx, jfloat sy) {
    return gEngine ? (jint)gEngine->mapPickTileSync((float)sx, (float)sy) : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapTileAt(JNIEnv*, jobject, jint layer, jint x, jint y) {
    return gEngine ? (jint)gEngine->mapTileAtSync((int)layer, (int)x, (int)y) : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapUndoCount(JNIEnv*, jobject) {
    return gEngine ? (jint)gEngine->mapUndoCount() : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapRedoCount(JNIEnv*, jobject) {
    return gEngine ? (jint)gEngine->mapRedoCount() : 0;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapLayerInfo(JNIEnv* env, jobject) {
    jint v[4] = {0, 0, 0, 0};
    if (gEngine) gEngine->mapLayerInfo(v);
    jintArray out = env->NewIntArray(4);
    if (out) env->SetIntArrayRegion(out, 0, 4, v);
    return out;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapSize(JNIEnv* env, jobject) {
    jint v[6] = {0, 0, 0, 0, 0, 0};
    if (gEngine) {
        v[0] = gEngine->mapW(); v[1] = gEngine->mapH();
        v[2] = gEngine->mapTileW(); v[3] = gEngine->mapTileH();
        int li[4] = {0, 0, 0, 0}; gEngine->mapLayerInfo(li);
        v[4] = li[0]; v[5] = li[1];
    }
    jintArray out = env->NewIntArray(6);
    if (out) env->SetIntArrayRegion(out, 0, 6, v);
    return out;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapTilesetInfo(JNIEnv* env, jobject) {
    jint v[6] = {0, 0, 0, 0, 0, 0};
    if (gEngine) gEngine->mapTsInfo(v);
    jintArray out = env->NewIntArray(6);
    if (out) env->SetIntArrayRegion(out, 0, 6, v);
    return out;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_endpix_nativeapp_MainActivity_nativeMapScene(JNIEnv*, jobject) {
    return gEngine ? (jint)gEngine->mapSceneOn() : 0;
}
