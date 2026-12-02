package pl.iconchanger

import android.graphics.Rect
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import kotlin.math.abs

/**
 * Przez Shizuku (uprawnienia ADB) robi za użytkownika:
 * ekran główny → przytrzymaj ikonę → Edytuj → zakładka „Moje ikony” → pierwsza ikona.
 * Odczytuje ekran poleceniem `uiautomator dump`, klika poleceniem `input`.
 */
object LauncherAutomation {
    private val EDIT = setOf("edytuj", "edit", "edytuj ikonę", "zmień ikonę", "change icon")
    private val CONFIRM = setOf("gotowe", "zastosuj", "ok", "done", "apply", "zapisz", "potwierdź", "ustaw")
    const val PACK_LABEL = "Moje ikony"

    data class Node(
        val text: String, val desc: String, val cls: String, val pkg: String,
        val clickable: Boolean, val selected: Boolean, val r: Rect,
    ) {
        val label get() = text.ifBlank { desc }.trim()
    }

    class Log {
        private val sb = StringBuilder()
        fun add(s: String) { sb.append("• ").append(s).append('\n') }
        override fun toString() = sb.toString()
    }

    private fun sh(vararg cmd: String) = ShizukuInstall.exec(arrayOf(*cmd))
    private fun sleep(ms: Long) = Thread.sleep(ms)
    private fun home() = sh("input", "keyevent", "KEYCODE_HOME")
    private fun back() = sh("input", "keyevent", "KEYCODE_BACK")
    private fun tap(n: Node) = sh("input", "tap", "${n.r.centerX()}", "${n.r.centerY()}")
    private fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Int = 300) =
        sh("input", "swipe", "$x1", "$y1", "$x2", "$y2", "$ms")

    private fun dump(log: Log): List<Node> {
        repeat(4) { attempt ->
            val (_, out) = sh("uiautomator", "dump", "/data/local/tmp/iconchanger_ui.xml")
            if (out.contains("dumped", ignoreCase = true)) {
                val (_, xml) = sh("cat", "/data/local/tmp/iconchanger_ui.xml")
                val nodes = parse(xml)
                if (nodes.isNotEmpty()) return nodes
            }
            log.add("odczyt ekranu nieudany (${attempt + 1}): ${out.trim().take(80)}")
            sleep(600)
        }
        return emptyList()
    }

    private val BOUNDS = Regex("\\[(-?\\d+),(-?\\d+)]\\[(-?\\d+),(-?\\d+)]")

    private fun parse(xml: String): List<Node> {
        val out = ArrayList<Node>()
        val start = xml.indexOf("<?xml")
        if (start < 0) return out
        return try {
            val p = Xml.newPullParser()
            p.setInput(StringReader(xml.substring(start)))
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                if (p.eventType != XmlPullParser.START_TAG || p.name != "node") continue
                val m = BOUNDS.find(p.getAttributeValue(null, "bounds") ?: "") ?: continue
                val (a, b, c, d) = m.destructured
                out += Node(
                    p.getAttributeValue(null, "text").orEmpty(),
                    p.getAttributeValue(null, "content-desc").orEmpty(),
                    p.getAttributeValue(null, "class").orEmpty(),
                    p.getAttributeValue(null, "package").orEmpty(),
                    p.getAttributeValue(null, "clickable") == "true",
                    p.getAttributeValue(null, "selected") == "true",
                    Rect(a.toInt(), b.toInt(), c.toInt(), d.toInt())
                )
            }
            out
        } catch (e: Exception) {
            out
        }
    }

    private fun visible(nodes: List<Node>) =
        nodes.map { it.label }.filter { it.isNotBlank() }.distinct().take(25).joinToString(" | ")

    private fun findApp(nodes: List<Node>, label: String, launcher: String) =
        nodes.firstOrNull {
            it.pkg == launcher && it.label.equals(label, ignoreCase = true) && it.r.width() > 0
        }

    /** Zwraca true, jeśli udało się przejść cały proces. */
    fun applyIcon(launcher: String, appLabel: String, packLabels: List<String>, log: Log): Boolean {
        home(); sleep(900)
        home(); sleep(800) // drugi HOME = pierwsza strona ekranu głównego
        var nodes = dump(log)
        if (nodes.isEmpty()) { log.add("Nie mogę odczytać ekranu"); return false }
        val w = nodes.maxOf { it.r.right }
        val h = nodes.maxOf { it.r.bottom }

        // 1) Znajdź ikonę aplikacji na stronach ekranu głównego
        var icon = findApp(nodes, appLabel, launcher)
        var page = 0
        while (icon == null && page < 6) {
            swipe(w * 85 / 100, h / 2, w * 15 / 100, h / 2, 250); sleep(800)
            nodes = dump(log); icon = findApp(nodes, appLabel, launcher); page++
        }
        // 2) …albo w szufladzie aplikacji
        if (icon == null) {
            log.add("Brak „$appLabel” na ekranie głównym – szukam w szufladzie")
            home(); sleep(800); home(); sleep(600)
            swipe(w / 2, h * 85 / 100, w / 2, h * 25 / 100, 300); sleep(1100)
            nodes = dump(log); icon = findApp(nodes, appLabel, launcher)
            var s = 0
            while (icon == null && s < 10) {
                swipe(w / 2, h * 75 / 100, w / 2, h * 35 / 100, 400); sleep(800)
                nodes = dump(log); icon = findApp(nodes, appLabel, launcher); s++
            }
        }
        if (icon == null) {
            log.add("Nie znalazłem ikony „$appLabel”. Widzę: ${visible(nodes)}")
            home(); return false
        }
        log.add("Ikona „$appLabel” znaleziona")

        // 3) Przytrzymaj → Edytuj
        swipe(icon.r.centerX(), icon.r.centerY(), icon.r.centerX(), icon.r.centerY(), 1100); sleep(1000)
        nodes = dump(log)
        val edit = nodes.firstOrNull { it.label.lowercase() in EDIT }
        if (edit == null) {
            log.add("Brak opcji „Edytuj”. Widzę: ${visible(nodes)}")
            back(); home(); return false
        }
        tap(edit); sleep(1600)

        // 4) Zakładka „Moje ikony” (przewijanie zakładek w lewo)
        nodes = dump(log)
        var tab = nodes.firstOrNull { it.label.equals(PACK_LABEL, ignoreCase = true) }
        var tries = 0
        while (tab == null && tries < 8) {
            val row = nodes.firstOrNull { n -> packLabels.any { n.label.equals(it, ignoreCase = true) } }
            if (row == null) {
                log.add("Nie widzę zakładek paczek. Widzę: ${visible(nodes)}")
                back(); home(); return false
            }
            swipe(w * 85 / 100, row.r.centerY(), w * 15 / 100, row.r.centerY(), 300); sleep(700)
            nodes = dump(log)
            tab = nodes.firstOrNull { it.label.equals(PACK_LABEL, ignoreCase = true) }
            tries++
        }
        if (tab == null) {
            log.add("Nie ma zakładki „$PACK_LABEL”. Widzę: ${visible(nodes)}")
            back(); home(); return false
        }
        tap(tab); sleep(1300)

        // 5) Pierwsza (najnowsza) ikona w zakładce
        nodes = dump(log)
        val tabNow = nodes.firstOrNull { it.label.equals(PACK_LABEL, ignoreCase = true) } ?: tab
        val first = nodes.filter {
            it.r.top > tabNow.r.bottom + 4 &&
                it.r.width() in (w / 14)..(w / 3) &&
                abs(it.r.width() - it.r.height()) < it.r.width() / 3 &&
                it.label.isBlank()
        }.minWithOrNull(compareBy<Node>({ it.r.top / 24 }, { it.r.left }))
        if (first == null) {
            log.add("Nie widzę ikon w zakładce. Widzę: ${visible(nodes)}")
            back(); home(); return false
        }
        tap(first); sleep(1200)

        // 6) Ewentualne potwierdzenie
        nodes = dump(log)
        nodes.firstOrNull { it.label.lowercase() in CONFIRM }?.let { tap(it); sleep(900) }
        log.add("Ikona ustawiona")
        home()
        return true
    }
}
