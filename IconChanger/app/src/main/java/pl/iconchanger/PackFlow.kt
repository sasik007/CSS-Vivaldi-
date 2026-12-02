package pl.iconchanger

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Buduje paczkę „Moje ikony” i instaluje ją (po cichu przez Shizuku, jeśli jest). */
object PackFlow {
    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun buildAndInstall(activity: AppCompatActivity, onFinished: () -> Unit = {}) {
        val silent = ShizukuInstall.granted()
        if (!silent && !activity.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(activity)
                .setTitle("Jednorazowe pozwolenie")
                .setMessage(
                    "Włącz „Zezwalaj z tego źródła”, wróć i naciśnij jeszcze raz.\n\n" +
                    "(Z aplikacją Shizuku to okno i potwierdzanie instalacji nie są potrzebne.)"
                )
                .setPositiveButton("Otwórz ustawienia") { _, _ ->
                    activity.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${activity.packageName}")
                        )
                    )
                }
                .setNegativeButton("Anuluj", null)
                .show()
            onFinished()
            return
        }
        val progress = AlertDialog.Builder(activity)
            .setMessage("Aktualizuję „Moje ikony”…")
            .setCancelable(false)
            .show()
        activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val r = PackBuilder(activity).build()
                    if (silent) {
                        ShizukuInstall.install(r.apk)?.let { error("Shizuku: $it") }
                        if (refreshLauncher(activity)) homePackage(activity)?.let {
                            Thread.sleep(800) // launcher musi najpierw zauważyć aktualizację
                            ShizukuInstall.restartLauncher(it)
                        }
                    } else {
                        Installer.install(activity, r.apk)
                    }
                    r
                }
            }
            progress.dismiss()
            onFinished()
            result.onSuccess { r ->
                val firstTime = !prefs(activity).getBoolean("helpShown", false)
                if (firstTime) {
                    prefs(activity).edit().putBoolean("helpShown", true).apply()
                    AlertDialog.Builder(activity)
                        .setTitle("Gotowe ✔")
                        .setMessage(
                            (if (silent) "" else "Najpierw naciśnij „Zainstaluj” / „Aktualizuj” w oknie systemu.\n\n") +
                            "Pierwszy raz dla danej aplikacji: przytrzymaj jej ikonę → Edytuj → " +
                            "zakładka „Moje ikony” → Twoja ikona jest pierwsza.\n\n" +
                            "Każda kolejna zmiana ikony tej aplikacji podmieni się już sama" +
                            (if (silent) " – od razu, w tle." else " po zatwierdzeniu aktualizacji.") +
                            "\n\nTa wskazówka pokaże się tylko raz."
                        )
                        .setPositiveButton("OK", null)
                        .show()
                } else {
                    Toast.makeText(
                        activity,
                        if (silent) "Ikona zmieniona ✔"
                        else "Potwierdź aktualizację – ikona zmieni się sama",
                        Toast.LENGTH_LONG
                    ).show()
                }
                if (r.skipped.isNotEmpty()) Toast.makeText(
                    activity, "Pominięto: ${r.skipped.joinToString()}", Toast.LENGTH_LONG
                ).show()
            }.onFailure { e ->
                AlertDialog.Builder(activity)
                    .setTitle("Błąd")
                    .setMessage(e.message ?: e.toString())
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    fun refreshLauncher(c: Context) = prefs(c).getBoolean("refreshLauncher", true)
    fun setRefreshLauncher(c: Context, v: Boolean) = prefs(c).edit().putBoolean("refreshLauncher", v).apply()

    private fun homePackage(c: Context): String? {
        val ri = c.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
        )
        return ri?.activityInfo?.packageName?.takeIf { it != "android" && it != c.packageName }
    }

    /** Wybór kształtu ikon. */
    fun chooseShape(activity: AppCompatActivity, onChosen: (IconShape) -> Unit) {
        val shapes = IconShape.values()
        val current = ShapeSettings.get(activity)
        AlertDialog.Builder(activity)
            .setTitle("Kształt ikon")
            .setSingleChoiceItems(shapes.map { it.label }.toTypedArray(), shapes.indexOf(current)) { d, which ->
                ShapeSettings.set(activity, shapes[which])
                d.dismiss()
                onChosen(shapes[which])
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }
}
