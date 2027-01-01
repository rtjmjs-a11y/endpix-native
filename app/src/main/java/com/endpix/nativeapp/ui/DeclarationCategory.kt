package com.endpix.nativeapp.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import kotlin.math.roundToInt

// 软件免责声明(中文最后一句固定为解释权条款; 三语同步)
private val disclaimerZh = listOf(
    "本应用（endpix）由个人开发者独立制作，开发过程中使用了 AI 辅助工具，仅供个人学习、研究与技术交流使用，不用于任何商业用途。本应用涉及的第三方开源组件、字体、素材及服务，其权利均归各自权利人所有；如有侵权，请联系开发者处理。",
    "本应用按「现状」提供，开发者不对其作任何明示或默示的保证，包括但不限于可用性、稳定性、准确性、完整性、适销性、特定用途适用性及不侵权保证。开发者不保证本应用不存在错误、中断、延迟、数据损坏或兼容性问题。",
    "使用本应用所产生的一切风险由用户自行承担。使用前请自行备份重要数据与作品；因使用或无法使用本应用而造成的任何直接或间接损失（包括但不限于作品或数据丢失、设备故障、利润或时间损失、第三方索赔等），开发者均不承担任何责任。",
    "用户应遵守所在国家或地区的法律法规及平台规则，不得将本应用用于任何违法违规、侵害他人合法权益或违反公序良俗的用途。因用户自身行为（包括但不限于导入、编辑、导出、发布内容及使用第三方网站或服务）产生的一切后果与法律责任，均由用户自行承担，与开发者无关。",
    "本应用可能包含跳转第三方网站或调用第三方服务的功能，该等网站与服务的内容、安全性及可用性由第三方负责，开发者不对其作出任何保证，亦不承担由此产生的任何责任。",
    "本免责声明可能随软件版本更新而调整，更新后的内容自发布之日起生效。若您不同意本声明的任何内容，请立即停止使用并卸载本应用；您继续使用本应用即视为已完整阅读、理解并同意本声明的全部内容。",
    "对于任何问题的所有解释权均为开发者所有。",
).joinToString("\n\n")

private val disclaimerEn = listOf(
    "This application (endpix) was independently created by an individual developer with the assistance of AI tools. It is provided for personal learning, research and technical exchange only, and must not be used for any commercial purpose. All third-party open-source components, fonts, assets and services involved remain the property of their respective owners; if you believe anything infringes your rights, please contact the developer.",
    "This application is provided \"as is\", without any express or implied warranty, including but not limited to warranties of availability, stability, accuracy, completeness, merchantability, fitness for a particular purpose and non-infringement. The developer does not guarantee that the application will be error-free, uninterrupted, timely, free of data corruption or compatible with all devices.",
    "All risks arising from the use of this application are borne by the user. Please back up important data and works before use. The developer shall not be liable for any direct or indirect loss (including but not limited to loss of works or data, device failure, loss of profit or time, third-party claims, etc.) caused by using or being unable to use this application.",
    "Users shall comply with the laws and regulations of their country or region and applicable platform rules, and shall not use this application for any illegal, unlawful, rights-infringing or public-order-violating purpose. All consequences and legal liabilities arising from the user's own actions (including but not limited to importing, editing, exporting or publishing content and using third-party websites or services) shall be borne solely by the user and are unrelated to the developer.",
    "This application may contain features that link to third-party websites or invoke third-party services. The content, security and availability of such websites and services are the responsibility of those third parties; the developer makes no warranty and assumes no liability for them.",
    "This disclaimer may be adjusted with software updates, and the updated version takes effect upon release. If you do not agree with any part of this disclaimer, please stop using and uninstall this application immediately. Continued use of this application means that you have read, understood and agreed to the entire disclaimer.",
    "The developer reserves all rights of interpretation regarding any matter.",
).joinToString("\n\n")

private val disclaimerId = listOf(
    "Aplikasi ini (endpix) dibuat secara mandiri oleh pengembang individu dengan bantuan alat AI. Aplikasi ini hanya disediakan untuk pembelajaran pribadi, riset, dan pertukaran teknis, dan tidak boleh digunakan untuk tujuan komersial apa pun. Semua komponen sumber terbuka, font, aset, dan layanan pihak ketiga yang terkait tetap menjadi milik pemilik hak masing-masing; jika Anda meyakini ada yang melanggar hak Anda, silakan hubungi pengembang.",
    "Aplikasi ini disediakan \"apa adanya\", tanpa jaminan tersurat maupun tersirat, termasuk namun tidak terbatas pada jaminan ketersediaan, stabilitas, akurasi, kelengkapan, kelayakan jual, kesesuaian untuk tujuan tertentu, dan non-pelanggaran. Pengembang tidak menjamin aplikasi ini bebas kesalahan, tidak terputus, tepat waktu, bebas kerusakan data, atau kompatibel dengan semua perangkat.",
    "Semua risiko yang timbul dari penggunaan aplikasi ini ditanggung oleh pengguna. Harap cadangkan data dan karya penting sebelum digunakan. Pengembang tidak bertanggung jawab atas segala kerugian langsung maupun tidak langsung (termasuk namun tidak terbatas pada kehilangan karya atau data, kerusakan perangkat, kehilangan keuntungan atau waktu, tuntutan pihak ketiga, dan lain-lain) yang disebabkan oleh penggunaan atau ketidakmampuan menggunakan aplikasi ini.",
    "Pengguna wajib mematuhi hukum dan peraturan di negara atau wilayahnya serta aturan platform yang berlaku, dan dilarang menggunakan aplikasi ini untuk tujuan apa pun yang melanggar hukum, melanggar hak orang lain, atau melanggar ketertiban umum. Segala konsekuensi dan tanggung jawab hukum yang timbul dari tindakan pengguna sendiri (termasuk namun tidak terbatas pada mengimpor, mengedit, mengekspor, atau menerbitkan konten serta menggunakan situs atau layanan pihak ketiga) sepenuhnya ditanggung oleh pengguna dan tidak berkaitan dengan pengembang.",
    "Aplikasi ini dapat memuat fitur yang menautkan ke situs pihak ketiga atau memanggil layanan pihak ketiga. Konten, keamanan, dan ketersediaan situs serta layanan tersebut menjadi tanggung jawab pihak ketiga; pengembang tidak memberikan jaminan dan tidak bertanggung jawab atas hal tersebut.",
    "Penafian ini dapat disesuaikan seiring pembaruan perangkat lunak, dan versi terbaru berlaku sejak diterbitkan. Jika Anda tidak setuju dengan bagian mana pun dari penafian ini, segera hentikan penggunaan dan hapus aplikasi ini. Penggunaan aplikasi ini secara berkelanjutan berarti Anda telah membaca, memahami, dan menyetujui seluruh isi penafian ini.",
    "Pengembang memiliki semua hak interpretasi atas segala masalah.",
).joinToString("\n\n")

private val disclaimerRu = listOf(
    "Это приложение (endpix) было самостоятельно создано отдельным разработчиком с помощью инструментов искусственного интеллекта. Он предназначен только для личного обучения, исследований и технического обмена и не может использоваться в каких-либо коммерческих целях. Все сторонние компоненты с открытым исходным кодом, шрифты, ресурсы и услуги остаются собственностью их соответствующих владельцев; если вы считаете, что что-либо нарушает ваши права, свяжитесь с разработчиком.",
    "Это приложение предоставляется «как есть», без каких-либо явных или подразумеваемых гарантий, включая, помимо прочего, гарантии доступности, стабильности, точности, полноты, товарной пригодности, пригодности для определенной цели и ненарушения прав. Разработчик не гарантирует, что приложение будет работать без ошибок, бесперебойно, своевременно, без повреждения данных или совместимо со всеми устройствами.",
    "Все риски, возникающие при использовании данного приложения, несет пользователь. Пожалуйста, сделайте резервную копию важных данных и работ перед использованием. Разработчик не несет ответственности за любые прямые или косвенные убытки (включая, помимо прочего, потерю работ или данных, сбой устройства, упущенную выгоду или время, претензии третьих лиц и т. д.), вызванные использованием или невозможностью использования данного приложения.",
    "Пользователи должны соблюдать законы и правила своей страны или региона, а также применимые правила платформы и не должны использовать это приложение в каких-либо незаконных, незаконных, нарушающих права или общественный порядок целях. Все последствия и юридическая ответственность, возникающие в результате собственных действий пользователя (включая, помимо прочего, импорт, редактирование, экспорт или публикацию контента, а также использование сторонних веб-сайтов или сервисов), несут исключительно пользователь и не связаны с разработчиком.",
    "Это приложение может содержать функции, которые ссылаются на сторонние веб-сайты или вызывают сторонние службы. За содержание, безопасность и доступность таких веб-сайтов и услуг отвечают третьи стороны; разработчик не дает никаких гарантий и не несет за них никакой ответственности.",
    "Этот отказ от ответственности может быть изменен с помощью обновлений программного обеспечения, и обновленная версия вступит в силу после выпуска. Если вы не согласны с какой-либо частью данного заявления об отказе от ответственности, немедленно прекратите использование и удалите это приложение. Продолжение использования этого приложения означает, что вы прочитали, поняли и согласились со всем отказом от ответственности.",
    "Разработчик оставляет за собой все права на интерпретацию любого вопроса.",
).joinToString("\n\n")

/**
 * 软件声明页(画布设置 / 地图设置共用, 内容完全一致):
 * 版本 + 自动检查更新 + 应用内更新 + 引擎 + 权限 + 免责声明.
 */
@Composable
fun DeclarationCategory(versionName: String) {
    val ctx = LocalContext.current
    var showThanks by remember { mutableStateOf(false) }
    Text(i18n("版本"), color = Color(0xFF8CA6D9), fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold)
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("endpix", color = Ep.Text, fontSize = 12.sp,
            modifier = Modifier.weight(1f))
        Text(versionName, color = Ep.Accent, fontSize = 11.sp)
    }
    // 自动检查更新: 每次进入应用查 GitHub Releases, 有更新只在软件更新右上角显示绿点(可关)
    DecRow(i18n("自动检查更新"),
        i18n("进入应用时检查新版本，有更新显示绿点",
            "Check for new versions on launch; a green dot appears when available",
            "Periksa versi baru saat aplikasi dibuka; titik hijau muncul jika tersedia",
            "Проверять новые версии при запуске; при наличии обновления появится зелёная точка")) {
        DecToggle(UpdatePrefs.autoCheck) {
            val v = !UpdatePrefs.autoCheck
            UpdatePrefs.autoCheck = v
            UpdatePrefs.onAutoCheck(v)
        }
    }
    // 应用内更新: GitHub Releases, 不走 endpix.com; 有更新时更新按钮右上角显示绿点
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    UpdateHub.downloading -> i18n("正在下载更新")
                    UpdateHub.readyToInstall -> i18n("更新已下载")
                    UpdateHub.pausedPartial -> i18n("更新下载已中断")
                    UpdateHub.hasUpdate -> i18n("发现新版本 ${UpdateHub.latestTag}",
                        "New version ${UpdateHub.latestTag} found",
                        "Versi baru ${UpdateHub.latestTag} ditemukan", "Найдена новая версия ${UpdateHub.latestTag}")
                    else -> i18n("软件更新")
                },
                color = Ep.Text, fontSize = 12.sp
            )
            Text(
                UpdateHub.status,
                color = Ep.Sub, fontSize = 8.sp, lineHeight = 11.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
            if (UpdateHub.downloading ||
                (UpdateHub.pausedPartial && UpdateHub.progress > 0)) {
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().height(3.dp)
                    .background(Ep.Panel2, RoundedCornerShape(2.dp))) {
                    Box(Modifier
                        .fillMaxWidth((UpdateHub.progress.coerceIn(0, 100)) / 100f)
                        .height(3.dp)
                        .background(Ep.Accent, RoundedCornerShape(2.dp)))
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        val busy = UpdateHub.checking || UpdateHub.downloading
        val showDot = UpdateHub.hasUpdate || UpdateHub.readyToInstall
        Box {
            Box(
                Modifier.height(30.dp)
                    .background(
                        if (busy) Ep.Panel2 else Ep.Accent,
                        RoundedCornerShape(4.dp)
                    )
                    .epClickable(enabled = !busy) {
                        when {
                            UpdateHub.readyToInstall ->
                                UpdateHub.installNow(ctx)
                            UpdateHub.hasUpdate ->
                                UpdateHub.downloadAndInstall(ctx)
                            else -> UpdateHub.check(ctx)
                        }
                    }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    when {
                        UpdateHub.downloading ->
                            "${UpdateHub.progress.coerceAtLeast(0)}%"
                        UpdateHub.readyToInstall -> i18n("立即安装")
                        UpdateHub.pausedPartial -> i18n("继续下载")
                        UpdateHub.hasUpdate -> i18n("下载更新")
                        else -> i18n("检查更新")
                    },
                    color = if (busy) Ep.Sub else Ep.Bg,
                    fontSize = 10.sp
                )
            }
            // 更新按钮右上角绿点(对齐按钮本体, 不再浮在行顶)
            if (showDot) {
                UpdateDotBadge(Modifier.align(Alignment.TopEnd).padding(2.dp))
            }
        }
    }
    Text(i18n("引擎"), color = Color(0xFF8CA6D9), fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold)
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("C++20 / NEON / GLES3", color = Ep.Text, fontSize = 12.sp,
            modifier = Modifier.weight(1f))
        Text("v2", color = Ep.Accent, fontSize = 11.sp)
    }
    Text(i18n("项目链接", "Project link", "Tautan proyek", "Ссылка на проект"),
        color = Color(0xFF8CA6D9), fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold)
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)
        .clickable {
            try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://github.com/rtjmjs-a11y/endpix-native")))
            } catch (_: Throwable) { }
        },
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(i18n("GitHub 开源项目", "GitHub open-source project", "Proyek sumber terbuka GitHub", "GitHub проект с открытым исходным кодом"),
                color = Ep.Text, fontSize = 12.sp)
            Text("https://github.com/rtjmjs-a11y/endpix-native",
                color = Ep.Accent, fontSize = 8.5.sp, lineHeight = 11.sp)
        }
        Text(i18n("打开", "Open", "Buka", "Открыть"), color = Ep.Accent, fontSize = 10.sp)
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)
        .epClickable(interactionSource = null, indication = null) { showThanks = true },
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(i18n("致谢名单", "Credits", "Daftar terima kasih", "Благодарности"),
                color = Ep.Text, fontSize = 12.sp)
            Text(i18n("制作者与赞助致谢", "Creator & sponsor thanks", "Pembuat & terima kasih sponsor", "Спасибо создателю и спонсору"),
                color = Ep.Sub, fontSize = 8.5.sp)
        }
        Text(i18n("查看", "View", "Lihat", "Вид"), color = Ep.Accent, fontSize = 10.sp)
    }
    Spacer(Modifier.height(8.dp))
    AppIconSettingsSection()
    Text(i18n("权限"), color = Color(0xFF8CA6D9), fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold)
    Text(i18n("文件导入/导出使用系统文件选择器（SAF），只在您选择的文件上读写；不申请网络、存储、相机、麦克风等运行时权限。"),
        color = Ep.Sub, fontSize = 9.sp, lineHeight = 13.sp,
        modifier = Modifier.padding(top = 5.dp))
    Spacer(Modifier.height(10.dp))
    Text(i18n("免责声明"), color = Color(0xFF8CA6D9), fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold)
    Text(i18n(disclaimerZh, disclaimerEn, disclaimerId, disclaimerRu),
        color = Ep.Sub, fontSize = 9.sp, lineHeight = 14.sp,
        modifier = Modifier.padding(top = 5.dp))
    if (showThanks) {
        Dialog(onDismissRequest = { showThanks = false }) {
            Column(
                Modifier.width(280.dp)
                    .epMenuBackground(RoundedCornerShape(6.dp))
                    .border(1.dp, Ep.Line, RoundedCornerShape(6.dp))
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(14.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("致谢名单", "Credits", "Daftar terima kasih", "Благодарности"),
                        color = Ep.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(10.dp))
                // 品牌落款: 内置品牌线稿图标(与横屏默认签名同款) + Century Craftsmanship / 世纪工艺
                val brandLogoSize = 41.6.dp   // 32.dp × 1.3
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Canvas(
                        Modifier.size(brandLogoSize).offset {
                            // 向右靠 0.1 个 logo 尺寸(原0.3退回0.2); 垂直方向让箭头几何中心(画布半高)落在两行文字可见间距中心(列顶下 22.67sp)
                            val x = (brandLogoSize * 0.1f).toPx()
                            val y = 22.67.sp.toPx() - (brandLogoSize * 0.5f).toPx()
                            IntOffset(x.roundToInt(), y.roundToInt())
                        }
                    ) {
                        drawBrandIconNative(drawContext.canvas.nativeCanvas, 0f, 0f,
                            size.width, 255)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Century Craftsmanship", color = Ep.Text, fontSize = 12.sp,
                            fontWeight = FontWeight.Medium, lineHeight = 24.sp)
                        Text("世纪工艺", color = Ep.Sub, fontSize = 10.sp,
                            lineHeight = 13.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Ep.Line))
                Spacer(Modifier.height(10.dp))
                Text(i18n("制作者：ANE^3(析夜雨)", "Creator: ANE^3(析夜雨)", "Pembuat: ANE^3(析夜雨)", "Создатель: ANE^3(析夜雨)"),
                    color = Ep.Text, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(6.dp))
                Text(i18n("致谢赞助：cost", "Sponsor thanks: cost", "Terima kasih sponsor: cost", "Благодарность спонсору: cost"),
                    color = Ep.Text, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(6.dp))
                Text(i18n("额外参考：Nottiled（原作者：WandsMire（万德斯.米尔））",
                    "Additional reference: Nottiled (original author: WandsMire (万德斯.米尔))",
                    "Referensi tambahan: Nottiled (penulis asli: WandsMire (万德斯.米尔))", "Дополнительная ссылка: Nottiled (автор оригинала: WandsMire (万德斯.米尔))"),
                    color = Ep.Text, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(6.dp))
                Text(i18n("非贡献仅列名：屑路人（XLRmmp）",
                    "Listed by name only (non-contributor): 屑路人 (XLRmmp)",
                    "Hanya dicantumkan nama (bukan kontributor): 屑路人 (XLRmmp)", "Указано только по имени (не участник): 屑路人 (XLRmmp)"),
                    color = Ep.Text, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(14.dp))
                Box(
                    Modifier.fillMaxWidth().height(30.dp)
                        .background(Ep.Danger.copy(alpha = 0.16f), RoundedCornerShape(4.dp))
                        .border(1.dp, Ep.Danger, RoundedCornerShape(4.dp))
                        .epClickable(interactionSource = null, indication = null) {
                            showThanks = false
                        },
                    contentAlignment = Alignment.Center
                ) { Text(i18n("关闭", "Close", "Tutup", "Закрывать"), color = Ep.DangerSoft, fontSize = 10.sp, fontWeight = FontWeight.Medium) }
            }
        }
    }
}



/** 与画布设置 SetRow 同款: 左侧标题+说明, 右侧控件. */
@Composable
private fun DecRow(label: String, sub: String, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(label, color = Ep.Text, fontSize = 12.sp)
            if (sub.isNotEmpty()) Text(sub, color = Ep.Sub, fontSize = 9.sp)
        }
        control()
    }
}

/** 与画布设置 SetToggle 同款. */
@Composable
private fun DecToggle(on: Boolean, onToggle: () -> Unit) {
    Box(
        Modifier.size(34.dp, 19.dp)
            .background(if (on) Ep.HighlightSel else Ep.Panel2, RoundedCornerShape(10.dp))
            .border(1.dp, if (on) Ep.HighlightSel else Ep.Line, RoundedCornerShape(10.dp))
            .epClickable(interactionSource = null, indication = null) { onToggle() }
            .padding(2.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart
    ) { Box(Modifier.size(14.dp).background(if (on) Color.Black else Color.White, RoundedCornerShape(7.dp))) }
}
