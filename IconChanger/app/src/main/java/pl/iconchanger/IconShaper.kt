package pl.iconchanger

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

enum class IconShape(val label: String) {
    SYSTEM("Automatyczny"),
    CIRCLE("Koło"),
    SQUIRCLE("Squircle"),
    ROUNDED("Zaokrąglony kwadrat"),
    TEARDROP("Łezka"),
    SQUARE("Kwadrat"),
    NONE("Bez zmian (oryginał z paczki)"),
}

object ShapeSettings {
    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun get(c: Context): IconShape =
        prefs(c).getString("shape", null)
            ?.let { runCatching { IconShape.valueOf(it) }.getOrNull() } ?: IconShape.SYSTEM

    fun set(c: Context, shape: IconShape) = prefs(c).edit().putString("shape", shape.name).apply()
}

/**
 * Dopasowuje dowolną ikonę do jednego kształtu: wycina samą treść ikony,
 * dodaje tło w kolorze jej krawędzi i przycina do wybranego kształtu.
 */
object IconShaper {
    const val SIZE = 256

    fun apply(src: Bitmap, shape: IconShape, size: Int = SIZE): Bitmap {
        val soft = if (src.config == Bitmap.Config.ARGB_8888) src
                   else src.copy(Bitmap.Config.ARGB_8888, false)
        if (shape == IconShape.NONE) return Bitmap.createScaledBitmap(soft, size, size, true)

        val square = squareContent(soft) ?: return Bitmap.createScaledBitmap(soft, size, size, true)
        val edge = edgeColor(square)
        // ikona z własnym tłem: wypełnia kształt; sam znak bez tła: mniejszy, na białym tle
        val bg = edge ?: Color.WHITE
        val zoom = if (edge != null) 1.08f else 0.62f

        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(bg)
        val d = size * zoom
        val off = (size - d) / 2f
        canvas.drawBitmap(
            square, null, RectF(off, off, off + d, off + d),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        )
        // maska kształtu (z wygładzaniem krawędzi)
        val mask = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(mask).drawPath(path(shape, size), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK })
        canvas.drawBitmap(mask, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        return out
    }

    /**
     * Oryginalna ikona aplikacji w wybranym kształcie. Ikony adaptacyjne
     * (większość nowych aplikacji) rysujemy z warstw, bez systemowej maski.
     */
    fun fromAppIcon(d: android.graphics.drawable.Drawable, shape: IconShape, size: Int = SIZE): Bitmap {
        if (d is AdaptiveIconDrawable && shape != IconShape.NONE) {
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            // warstwy mają 108dp, widoczne jest środkowe 72dp → 25% zapasu z każdej strony
            val inset = size / 4
            for (layer in listOfNotNull(d.background, d.foreground)) {
                layer.setBounds(-inset, -inset, size + inset, size + inset)
                layer.draw(c)
            }
            val mask = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            Canvas(mask).drawPath(path(shape, size), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK })
            c.drawBitmap(mask, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
            return out
        }
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(bmp))
        return apply(bmp, shape, size)
    }

    fun path(shape: IconShape, size: Int): Path {
        val s = size.toFloat()
        val r = s / 2f
        return when (shape) {
            IconShape.SYSTEM -> systemPath(size) ?: path(IconShape.SQUIRCLE, size)
            IconShape.CIRCLE -> Path().apply { addCircle(r, r, r, Path.Direction.CW) }
            IconShape.SQUIRCLE -> Path().apply {
                val steps = 180
                for (i in 0..steps) {
                    val t = 2 * Math.PI * i / steps
                    val c = cos(t); val sn = sin(t)
                    val x = r + r * (sign(c) * sqrt(abs(c))).toFloat()
                    val y = r + r * (sign(sn) * sqrt(abs(sn))).toFloat()
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
            IconShape.ROUNDED -> Path().apply {
                addRoundRect(RectF(0f, 0f, s, s), s * 0.22f, s * 0.22f, Path.Direction.CW)
            }
            IconShape.TEARDROP -> Path().apply {
                val small = s * 0.1f
                addRoundRect(
                    RectF(0f, 0f, s, s),
                    floatArrayOf(r, r, r, r, small, small, r, r),
                    Path.Direction.CW
                )
            }
            IconShape.SQUARE, IconShape.NONE -> Path().apply { addRect(0f, 0f, s, s, Path.Direction.CW) }
        }
    }

    /**
     * Kształt ikon z systemu. OxygenOS zgłasza tu zwykły kwadrat (zaokrągla
     * dopiero launcher), więc wtedy używamy zaokrąglonego kwadratu jak w OxygenOS.
     */
    private fun systemPath(size: Int): Path? = try {
        val d = AdaptiveIconDrawable(ColorDrawable(Color.BLACK), ColorDrawable(Color.BLACK))
        d.setBounds(0, 0, size, size)
        val p = Path(d.iconMask)
        val region = android.graphics.Region().apply {
            setPath(p, android.graphics.Region(0, 0, size, size))
        }
        val corner = maxOf(2, size / 32)
        if (region.contains(corner, corner)) path(IconShape.ROUNDED, size) else p
    } catch (e: Exception) {
        null
    }

    /** Wycina nieprzezroczystą treść i centruje ją w kwadracie. */
    private fun squareContent(b: Bitmap): Bitmap? {
        val w = b.width; val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        var l = w; var t = h; var rr = -1; var bb = -1
        for (y in 0 until h) for (x in 0 until w) {
            // tylko pełne piksele – cień pod ikoną (półprzezroczysty) jest pomijany
            if ((px[y * w + x] ushr 24) >= 230) {
                if (x < l) l = x; if (x > rr) rr = x
                if (y < t) t = y; if (y > bb) bb = y
            }
        }
        if (rr < l || bb < t) return null
        val cw = rr - l + 1; val ch = bb - t + 1
        val side = max(cw, ch)
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(
            b, Rect(l, t, rr + 1, bb + 1),
            Rect((side - cw) / 2, (side - ch) / 2, (side - cw) / 2 + cw, (side - ch) / 2 + ch),
            Paint(Paint.FILTER_BITMAP_FLAG)
        )
        return out
    }

    /** Kolor przy brzegu ikony – nim wypełniamy rogi nowego kształtu. */
    private fun edgeColor(b: Bitmap): Int? {
        val c = b.width / 2f
        val rs = ArrayList<Int>(); val gs = ArrayList<Int>(); val bs = ArrayList<Int>()
        for (i in 0 until 16) {
            val a = 2 * Math.PI * i / 16
            val x = (c + c * 0.80f * cos(a)).toInt().coerceIn(0, b.width - 1)
            val y = (c + c * 0.80f * sin(a)).toInt().coerceIn(0, b.height - 1)
            val p = b.getPixel(x, y)
            if (Color.alpha(p) >= 230) { rs += Color.red(p); gs += Color.green(p); bs += Color.blue(p) }
        }
        if (rs.size < 12) return null
        // mediana – odporna na pojedyncze kolorowe elementy przy brzegu
        fun med(l: ArrayList<Int>) = l.sorted()[l.size / 2]
        return Color.rgb(med(rs), med(gs), med(bs))
    }
}
