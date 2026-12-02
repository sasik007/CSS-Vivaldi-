package pl.iconchanger

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

data class AppEntry(val label: String, val packageName: String, val activity: String)

object Apps {
    private fun launcherIntent() =
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

    fun load(context: Context): List<AppEntry> {
        val pm = context.packageManager
        return pm.queryIntentActivities(launcherIntent(), 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .map {
                AppEntry(
                    it.loadLabel(pm).toString(),
                    it.activityInfo.packageName,
                    it.activityInfo.name
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    /** Wszystkie aktywności "z ikoną" danej aplikacji (niektóre mają kilka). */
    fun launcherActivities(context: Context, pkg: String): List<String> =
        context.packageManager
            .queryIntentActivities(launcherIntent().setPackage(pkg), 0)
            .map { it.activityInfo.name }
            .distinct()

    fun label(context: Context, pkg: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }
}

/** Wybrane ikony zapisane jako PNG w pamięci aplikacji: files/chosen/<pakiet>.png */
class ChoiceStore(private val context: Context) {
    private val dir = File(context.filesDir, "chosen").apply { mkdirs() }
    private val slots = context.getSharedPreferences("slots", Context.MODE_PRIVATE)

    /**
     * Stałe miejsce (slot_XXX) dla każdej aplikacji – dzięki temu ikony już
     * ustawione w OxygenOS nie zamieniają się po aktualizacji paczki.
     */
    fun slotFor(pkg: String): Int {
        val existing = slots.getInt(pkg, -1)
        if (existing >= 0) return existing
        val used = slots.all.filter { it.key != pkg }.mapNotNull { it.value as? Int }.toSet()
        var i = 0
        while (i in used) i++
        slots.edit().putInt(pkg, i).apply()
        return i
    }

    /** Ikona po dopasowaniu do wybranego kształtu. */
    fun loadShaped(pkg: String): Bitmap? =
        load(pkg)?.let { IconShaper.apply(it, ShapeSettings.get(context)) }

    fun file(pkg: String) = File(dir, "$pkg.png")
    fun has(pkg: String) = file(pkg).exists()
    fun version(pkg: String) = file(pkg).lastModified()

    fun save(pkg: String, bitmap: Bitmap) {
        file(pkg).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    fun remove(pkg: String) {
        file(pkg).delete()
        slots.edit().remove(pkg).apply()
    }

    fun load(pkg: String): Bitmap? = BitmapFactory.decodeFile(file(pkg).absolutePath)

    /** Najnowsze wybory na początku – w OxygenOS będą pierwsze w zakładce „Moje ikony”. */
    fun all(): List<String> =
        (dir.listFiles() ?: emptyArray())
            .filter { it.name.endsWith(".png") }
            .sortedByDescending { it.lastModified() }
            .map { it.name.removeSuffix(".png") }
}
