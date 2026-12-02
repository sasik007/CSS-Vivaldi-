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

    fun buildAndInstall(
        activity: AppCompatActivity,
        target: AppEntry? = null,
        onFinished: () -> Unit = {},
    ) {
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
            .setMessage("Aktualizuję „Moje ikony”…\n(z paczką bazową może to potrwać kilkanaście sekund)")
            .setCancelable(false)
            .show()
        activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val r = PackBuilder(activity).build()
                    if (silent) {
                        ShizukuInstall.install(r.apk)?.let { error("Shizuku: $it") }
                        if (refreshLauncher(activity) || (target != null && autoApply(activity)))
                            homePackage(activity)?.let {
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
                if (silent && target != null && autoApply(activity)) {
                    runAutomation(activity, target)
                    return@onSuccess
                }
                val firstTime = !prefs(activity).getBoolean("helpShown", false)
                if (firstTime) {
                    prefs(activity).edit().putBoolean("helpShown", true).apply()
                    AlertDialog.Builder(activity)
                        .setTitle("Gotowe ✔")
                        .setMessage(
                            (if (silent) "" else "Najpierw naciśnij „Zainstaluj” / „Aktualizuj” w oknie systemu.\n\n") +
                            "Ustaw RAZ „Moje ikony” jako styl ikon telefonu:\n" +
                            "Ustawienia → Tapety i styl → Ikony → „Moje ikony”.\n\n" +
                            "Od tej chwili każda zmiana ikony lub kształtu w tej aplikacji pojawi się sama" +
                            (if (silent) ", w tle." else " po potwierdzeniu aktualizacji.") +
                            " Kształt wszystkich ikon zmieniasz tutaj przyciskiem „Kształt”.\n\n" +
                            "Ta wskazówka pokaże się tylko raz."
                        )
                        .setPositiveButton("OK", null)
                        .show()
                } else {
                    Toast.makeText(
                        activity,
                        if (silent) "Gotowe ✔ ikony zaktualizowane"
                        else "Potwierdź aktualizację „Moich ikon”",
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

    fun autoApply(c: Context) = prefs(c).getBoolean("autoApply2", false)
    fun setAutoApply(c: Context, v: Boolean) = prefs(c).edit().putBoolean("autoApply2", v).apply()

    /** Wszystkie aplikacje w „Moich ikonach” (jeden kształt dla całego telefonu). */
    fun includeAll(c: Context) = prefs(c).getBoolean("includeAll", true)
    fun setIncludeAll(c: Context, v: Boolean) = prefs(c).edit().putBoolean("includeAll", v).apply()

    fun takeLastLog(c: Context): String? {
        val s = prefs(c).getString("lastLog", null)
        if (s != null) prefs(c).edit().remove("lastLog").apply()
        return s
    }

    /** Automatyczne „Edytuj → Moje ikony” w launcherze (przez Shizuku). */
    private fun runAutomation(activity: AppCompatActivity, target: AppEntry) {
        val launcher = homePackage(activity) ?: return
        val app = activity.applicationContext
        Toast.makeText(app, "Ustawiam ikonę „${target.label}”… nie dotykaj ekranu", Toast.LENGTH_LONG).show()
        Thread {
            val log = LauncherAutomation.Log()
            val labels = runCatching { IconPackManager(app).installedPacks().map { it.label } }
                .getOrDefault(emptyList()) + LauncherAutomation.PACK_LABEL
            val ok = runCatching {
                LauncherAutomation.applyIcon(launcher, target.label, labels, log)
            }.getOrElse { log.add("Błąd: ${it.message}"); false }
            if (!ok) {
                prefs(app).edit().putString("lastLog", log.toString()).apply()
                runCatching {
                    ShizukuInstall.exec(arrayOf("am", "start", "-n", "${app.packageName}/.MainActivity"))
                }
            }
        }.start()
    }

    /** Paczka bazowa: ikony dla wszystkich pozostałych aplikacji. */
    fun basePack(c: Context): String? = prefs(c).getString("basePack", null)
    fun setBasePack(c: Context, pkg: String?) = prefs(c).edit().putString("basePack", pkg).apply()

    fun chooseBasePack(activity: AppCompatActivity, packs: List<IconPack>, onChosen: () -> Unit) {
        val labels = listOf("Brak – tylko moje wybrane ikony") + packs.map { it.label }
        val current = basePack(activity)
        val checked = packs.indexOfFirst { it.packageName == current } + 1
        AlertDialog.Builder(activity)
            .setTitle("Paczka bazowa")
            .setSingleChoiceItems(labels.toTypedArray(), checked) { d, which ->
                setBasePack(activity, if (which == 0) null else packs[which - 1].packageName)
                d.dismiss()
                onChosen()
            }
            .setNegativeButton("Anuluj", null)
            .show()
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
