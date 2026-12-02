package pl.iconchanger

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.File

/** Cicha instalacja paczki przez Shizuku (bez okna „Zainstaluj”). Opcjonalne. */
object ShizukuInstall {
    const val REQUEST_CODE = 4711

    fun running(): Boolean = try { Shizuku.pingBinder() } catch (e: Throwable) { false }

    fun granted(): Boolean = try {
        running() && !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) {
        false
    }

    fun requestIfNeeded() {
        try {
            if (running() && !Shizuku.isPreV11() && !granted() &&
                !Shizuku.shouldShowRequestPermissionRationale()
            ) Shizuku.requestPermission(REQUEST_CODE)
        } catch (e: Throwable) { /* brak Shizuku */ }
    }

    private fun exec(cmd: Array<String>, stdin: File? = null): Pair<Int, String> {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        )
        m.isAccessible = true
        val p = m.invoke(null, cmd, null, null) as Process
        p.outputStream.use { o -> stdin?.inputStream()?.use { it.copyTo(o) } }
        val out = p.inputStream.bufferedReader().readText() + p.errorStream.bufferedReader().readText()
        return p.waitFor() to out
    }

    /** Zwraca null przy sukcesie albo opis błędu. */
    fun install(apk: File): String? {
        val (code, out) = exec(arrayOf("pm", "install", "-r", "-S", apk.length().toString()), apk)
        return if (code == 0 && out.contains("Success")) null else out.ifBlank { "kod $code" }
    }

    /**
     * Restart ekranu głównego, żeby launcher od razu wczytał nowe ikony
     * z paczki (zwykle trwa to sekundę, nic nie znika).
     */
    fun restartLauncher(homePackage: String) {
        runCatching { exec(arrayOf("am", "force-stop", homePackage)) }
    }
}
