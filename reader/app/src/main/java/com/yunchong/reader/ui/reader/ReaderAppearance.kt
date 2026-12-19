package com.yunchong.reader.ui.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.widget.ImageView
import java.io.File

/**
 * 阅读外观：自定义背景图 + 透明度 + 模糊 + 文字遮罩。
 *
 * 「玻璃质感」做法（参考 Windows 11 的 Mica/Acrylic）：
 * 背景图 → 模糊（API 31+ 用 RenderEffect，低版本降采样近似）→ 叠加半透明文字遮罩 → 正文绘制在最上层。
 */
class ReaderAppearance(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var backgroundPath: String?
        get() = prefs.getString(KEY_PATH, null)
        set(value) {
            prefs.edit().putString(KEY_PATH, value).apply()
        }

    /** 背景图不透明度 0..255。 */
    var backgroundAlpha: Int
        get() = prefs.getInt(KEY_ALPHA, 255)
        set(value) = prefs.edit().putInt(KEY_ALPHA, value.coerceIn(0, 255)).apply()

    /** 模糊半径 0..25（0 = 不模糊）。 */
    var blurRadius: Int
        get() = prefs.getInt(KEY_BLUR, 0)
        set(value) = prefs.edit().putInt(KEY_BLUR, value.coerceIn(0, 25)).apply()

    /** 文字层遮罩不透明度 0..235（越大越不透明，正文越清晰）。 */
    var scrimAlpha: Int
        get() = prefs.getInt(KEY_SCRIM, 190)
        set(value) = prefs.edit().putInt(KEY_SCRIM, value.coerceIn(0, 235)).apply()

    /** 正文字号（px），边缘手势可调。 */
    var textSizePx: Float
        get() = prefs.getFloat(KEY_TEXT_SIZE, 0f).takeIf { it > 0f } ?: 46f
        set(value) = prefs.edit().putFloat(KEY_TEXT_SIZE, value.coerceIn(28f, 120f)).apply()

    /** 行距（额外 px）。 */
    var lineSpacingExtraPx: Int
        get() = prefs.getInt(KEY_LINE_SPACING, 12)
        set(value) = prefs.edit().putInt(KEY_LINE_SPACING, value.coerceIn(0, 60)).apply()

    /** 上下页衔接行数（0–3）：新页顶部重复上一页末尾几行。 */
    var overlapLines: Int
        get() = prefs.getInt(KEY_OVERLAP_LINES, 1)
        set(value) = prefs.edit().putInt(KEY_OVERLAP_LINES, value.coerceIn(0, 3)).apply()

    /** 翻页动画：0=滑动 1=淡入淡出 2=无动画。 */
    var pageAnim: Int
        get() = prefs.getInt(KEY_PAGE_ANIM, 0)
        set(value) = prefs.edit().putInt(KEY_PAGE_ANIM, value.coerceIn(0, 2)).apply()

    /** 翻页所需滑动距离占屏宽的比例（百分比 6–40，越小越灵敏）。 */
    var swipeThresholdPercent: Int
        get() = prefs.getInt(KEY_SWIPE_THRESHOLD, 16)
        set(value) = prefs.edit().putInt(KEY_SWIPE_THRESHOLD, value.coerceIn(6, 40)).apply()

    /** 段后间距（额外 px）：0 = 紧排，越大段与段之间越松。 */
    var paragraphSpacingPx: Int
        get() = prefs.getInt(KEY_PARAGRAPH_SPACING, 0)
        set(value) = prefs.edit().putInt(KEY_PARAGRAPH_SPACING, value.coerceIn(0, 60)).apply()

    /** 打开书时是否修复「句子被硬换行截断」的问题。 */
    var repairLineBreaks: Boolean
        get() = prefs.getBoolean(KEY_REPAIR_LINE_BREAKS, false)
        set(value) = prefs.edit().putBoolean(KEY_REPAIR_LINE_BREAKS, value).apply()

    /** 是否在章节首页显示章节名。 */
    var showChapterTitle: Boolean
        get() = prefs.getBoolean(KEY_SHOW_TITLE, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_TITLE, value).apply()

    /** 夜间模式：正文画布、状态行、底栏、进度面板一起换成深色。 */
    var nightMode: Boolean
        get() = prefs.getBoolean(KEY_NIGHT_MODE, false)
        set(value) = prefs.edit().putBoolean(KEY_NIGHT_MODE, value).apply()

    /** 正文左右留白（dp）。 */
    var sidePaddingDp: Int
        get() = prefs.getInt(KEY_SIDE_PADDING, 12)
        set(value) = prefs.edit().putInt(KEY_SIDE_PADDING, value.coerceIn(0, 40)).apply()

    /** 是否使用衬线字体（默认是，接近纸书）。保留给旧数据兼容。 */
    var serifFont: Boolean
        get() = prefs.getBoolean(KEY_SERIF, true)
        set(value) = prefs.edit().putBoolean(KEY_SERIF, value).apply()

    /** 字体：`serif` / `sans` / `asset:<文件名>` / `file:<文件名>`。 */
    var fontKey: String
        get() = prefs.getString(KEY_FONT_KEY, "serif") ?: "serif"
        set(value) = prefs.edit().putString(KEY_FONT_KEY, value).apply()

    /** 已导入的自定义字体目录。 */
    fun fontsDir(): java.io.File = java.io.File(appContext.filesDir, "fonts").apply { mkdirs() }

    /** 已导入字体文件列表（ttf / otf）。 */
    fun importedFonts(): List<java.io.File> {
        val dir = fontsDir()
        return dir.listFiles()
            ?.filter { it.isFile && (it.name.endsWith(".ttf", true) || it.name.endsWith(".otf", true)) }
            ?.sortedBy { it.name }
            ?: emptyList()
    }

    /** 导入字体文件：复制到私有目录，返回新文件名。 */
    fun importFont(source: java.io.InputStream, displayName: String): String? {
        val ext = if (displayName.endsWith(".otf", true)) "otf" else "ttf"
        val base = displayName.substringBeforeLast('.').ifBlank { "font" }
            .replace(Regex("[^A-Za-z0-9\\u4e00-\\u9fa5_-]"), "_")
        val target = java.io.File(fontsDir(), "$base.$ext")
        return try {
            source.use { input -> target.outputStream().use { input.copyTo(it) } }
            target.name
        } catch (t: Throwable) {
            null
        }
    }

    fun deleteFont(name: String): Boolean = java.io.File(fontsDir(), name).delete()

    val hasBackground: Boolean
        get() = backgroundPath?.let { File(it).exists() } == true

    fun clearBackground() {
        backgroundPath = null
    }

    /** 供 SurfaceView 直接绘制的背景位图（已按模糊强度做近似柔化）。 */
    fun loadBackground(): Bitmap? {
        val path = backgroundPath ?: return null
        if (!File(path).exists()) return null
        val bitmap = decodeSampled(path, MAX_DIMENSION) ?: return null
        return if (blurRadius > 0) blurApprox(bitmap, blurRadius) else bitmap
    }

    /** 近似模糊：先降采样再放大，视觉上接近高斯模糊，成本极低。 */
    private fun blurApprox(bitmap: Bitmap, radius: Int): Bitmap {
        val factor = (2 + radius / 3).coerceIn(2, 16)
        val small = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width / factor).coerceAtLeast(1),
            (bitmap.height / factor).coerceAtLeast(1),
            true
        )
        return Bitmap.createScaledBitmap(small, bitmap.width, bitmap.height, true)
    }

    fun apply(imageView: ImageView, scrim: View) {
        val path = backgroundPath
        if (path == null || !File(path).exists()) {
            imageView.visibility = View.GONE
            imageView.setImageDrawable(null)
            imageView.setRenderEffect(null)
            scrim.setBackgroundColor(Color.TRANSPARENT)
            return
        }

        val bitmap = decodeSampled(path, MAX_DIMENSION)
        if (bitmap == null) {
            imageView.visibility = View.GONE
            return
        }

        imageView.visibility = View.VISIBLE
        imageView.setImageBitmap(bitmap)
        imageView.alpha = backgroundAlpha / 255f

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            imageView.setRenderEffect(
                if (blurRadius > 0) {
                    android.graphics.RenderEffect.createBlurEffect(
                        blurRadius.toFloat(),
                        blurRadius.toFloat(),
                        Shader.TileMode.MIRROR
                    )
                } else {
                    null
                }
            )
        } else if (blurRadius > 0) {
            // 低版本近似：先降采样再放大，得到柔化效果
            imageView.setImageBitmap(downscale(bitmap, 8))
        }

        // 文字遮罩：以纸张底色为基准的半透明覆盖，保证正文对比度
        scrim.setBackgroundColor(
            Color.argb(scrimAlpha, 0xFA, 0xF9, 0xF6)
        )
    }

    private fun decodeSampled(path: String, maxDimension: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) {
                sample *= 2
            }
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (t: Throwable) {
            null
        }
    }

    private fun downscale(bitmap: Bitmap, factor: Int): Bitmap {
        val width = (bitmap.width / factor).coerceAtLeast(1)
        val height = (bitmap.height / factor).coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }

    private companion object {
        const val PREFS = "reader_appearance"
        const val KEY_PATH = "background_path"
        const val KEY_ALPHA = "background_alpha"
        const val KEY_BLUR = "blur_radius"
        const val KEY_SCRIM = "scrim_alpha"
        const val KEY_TEXT_SIZE = "text_size_px"
        const val KEY_LINE_SPACING = "line_spacing_px"
    const val KEY_PARAGRAPH_SPACING = "paragraph_spacing_px"
    const val KEY_SWIPE_THRESHOLD = "swipe_threshold_percent"
    const val KEY_OVERLAP_LINES = "overlap_lines"
    const val KEY_PAGE_ANIM = "page_anim"
    const val KEY_REPAIR_LINE_BREAKS = "repair_line_breaks"
        const val KEY_SHOW_TITLE = "show_chapter_title"
        const val KEY_NIGHT_MODE = "night_mode"
        const val KEY_SIDE_PADDING = "side_padding_dp"
        const val KEY_SERIF = "serif_font"
        const val KEY_FONT_KEY = "font_key"
        const val MAX_DIMENSION = 2048
    }
}
