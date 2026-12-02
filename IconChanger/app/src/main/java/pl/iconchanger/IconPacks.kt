package pl.iconchanger

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.graphics.Bitmap
import android.util.DisplayMetrics
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toBitmap
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.util.concurrent.ConcurrentHashMap

data class IconPack(val packageName: String, val label: String)

/** Jedna grafika z paczki. [listed] = paczka sama ją opisała w appfilter/drawable.xml. */
data class PackIcon(val pack: String, val name: String, val resId: Int, val listed: Boolean)

class PackData(val icons: List<PackIcon>, val componentMap: Map<String, String>)

class IconPackManager(private val context: Context) {
    private val pm = context.packageManager
    private val resCache = ConcurrentHashMap<String, Resources>()
    private val packCache = ConcurrentHashMap<String, PackData>()

    fun loadPackCached(pkg: String, includeUnlisted: Boolean): PackData =
        packCache.getOrPut("$pkg|$includeUnlisted") { loadPack(pkg, includeUnlisted) }

    /** Wszystkie zainstalowane paczki ikon (format Nova / ADW / Apex / GO itd.). */
    @Suppress("DEPRECATION")
    fun installedPacks(): List<IconPack> {
        val found = LinkedHashMap<String, IconPack>()
        val intents = ACTIONS.map { Intent(it) } + CATEGORIES.map {
            Intent(Intent.ACTION_MAIN).addCategory(it)
        }
        for (intent in intents) {
            val list = try {
                pm.queryIntentActivities(intent, PackageManager.GET_META_DATA)
            } catch (e: Exception) {
                emptyList()
            }
            for (ri in list) {
                val pkg = ri.activityInfo.packageName
                if (pkg == MyPack.PACKAGE || pkg == context.packageName || pkg in found) continue
                val label = try {
                    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                } catch (e: Exception) {
                    ri.loadLabel(pm).toString()
                }
                found[pkg] = IconPack(pkg, label)
            }
        }
        return found.values.sortedBy { it.label.lowercase() }
    }

    fun resources(pkg: String): Resources =
        resCache.getOrPut(pkg) { pm.getResourcesForApplication(pkg) }

    /**
     * Wczytuje listę ikon paczki: najpierw te z drawable.xml / appfilter.xml,
     * a potem (opcjonalnie) wszystkie pozostałe grafiki zaszyte w paczce –
     * to właśnie te „brakujące”, których nie pokazuje wybierak OxygenOS.
     */
    fun loadPack(pkg: String, includeUnlisted: Boolean): PackData {
        val res = resources(pkg)
        val names = LinkedHashSet<String>()
        val components = HashMap<String, String>()

        parseXml(res, pkg, "drawable") { p ->
            if (p.name == "item") p.getAttributeValue(null, "drawable")?.let { names.add(it) }
        }
        parseXml(res, pkg, "appfilter") { p ->
            if (p.name == "item") {
                val drawable = p.getAttributeValue(null, "drawable")
                val component = p.getAttributeValue(null, "component")
                if (!drawable.isNullOrBlank()) {
                    names.add(drawable)
                    componentKey(component)?.let { components.putIfAbsent(it, drawable) }
                }
            }
        }

        val icons = ArrayList<PackIcon>()
        val seen = HashSet<Int>()
        for (n in names) {
            val id = iconId(res, pkg, n)
            if (id != 0 && seen.add(id)) icons += PackIcon(pkg, n, id, true)
        }
        if (includeUnlisted) {
            for ((n, id) in enumerateImages(res)) {
                if (seen.add(id) && !isJunk(n)) icons += PackIcon(pkg, n, id, false)
            }
        }
        return PackData(icons, components)
    }

    /** Ikona, którą paczka przypisała do danej aplikacji (jeśli jest). */
    fun findMatch(data: PackData, pkg: String, activities: List<String>): String? {
        for (a in activities) data.componentMap["$pkg/$a"]?.let { return it }
        val prefix = "$pkg/"
        return data.componentMap.entries.firstOrNull { it.key.startsWith(prefix) }?.value
    }

    /** „pakiet|nazwa” → ikona (dla ulubionych i ostatnich). */
    fun resolve(entry: String): PackIcon? = runCatching {
        val pack = entry.substringBefore('|')
        val name = entry.substringAfter('|')
        val id = iconId(resources(pack), pack, name)
        if (id != 0) PackIcon(pack, name, id, true) else null
    }.getOrNull()

    fun loadBitmap(pkg: String, resId: Int, size: Int): Bitmap? = try {
        val d = ResourcesCompat.getDrawableForDensity(
            resources(pkg), resId, DisplayMetrics.DENSITY_XXXHIGH, null
        )
        d?.toBitmap(size, size, Bitmap.Config.ARGB_8888)
    } catch (e: Throwable) {
        null
    }

    @SuppressLint("DiscouragedApi")
    private fun iconId(res: Resources, pkg: String, name: String): Int {
        val id = res.getIdentifier(name, "drawable", pkg)
        return if (id != 0) id else res.getIdentifier(name, "mipmap", pkg)
    }

    /** Przechodzi po tablicy zasobów paczki i zwraca wszystkie drawable i mipmap. */
    private fun enumerateImages(res: Resources): List<Pair<String, Int>> {
        val out = ArrayList<Pair<String, Int>>()
        for (type in 1..0xFF) {
            val base = 0x7f000000 or (type shl 16)
            val typeName = typeNameOf(res, base, type) ?: continue
            if (typeName != "drawable" && typeName != "mipmap") continue
            var misses = 0
            var entry = 0
            while (misses < 200 && entry <= 0xFFFF) {
                val id = base or entry
                try {
                    out += res.getResourceEntryName(id) to id
                    misses = 0
                } catch (e: Resources.NotFoundException) {
                    misses++
                }
                entry++
            }
        }
        return out
    }

    private fun typeNameOf(res: Resources, base: Int, type: Int): String? {
        // pierwszy istniejący wpis w typie mówi nam, jaki to typ
        for (entry in 0 until 32) {
            try {
                return res.getResourceTypeName(base or entry)
            } catch (e: Resources.NotFoundException) {
                // dalej
            }
        }
        return null
    }

    private fun isJunk(name: String): Boolean =
        name.startsWith("$") || JUNK_PREFIXES.any { name.startsWith(it) }

    private fun parseXml(res: Resources, pkg: String, file: String, onTag: (XmlPullParser) -> Unit) {
        @SuppressLint("DiscouragedApi")
        val id = res.getIdentifier(file, "xml", pkg)
        val parser: XmlPullParser = try {
            if (id != 0) res.getXml(id) else {
                XmlPullParserFactory.newInstance().newPullParser().apply {
                    setInput(res.assets.open("$file.xml"), "UTF-8")
                }
            }
        } catch (e: Exception) {
            return
        }
        try {
            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) onTag(parser)
                ev = parser.next()
            }
        } catch (e: Exception) {
            // uszkodzony XML – używamy tego, co udało się wczytać
        } finally {
            (parser as? XmlResourceParser)?.close()
        }
    }

    companion object {
        val ACTIONS = listOf(
            "org.adw.launcher.THEMES",
            "com.novalauncher.THEME",
            "com.teslacoilsw.launcher.THEME",
            "com.anddoes.launcher.THEME",
            "com.gau.go.launcherex.theme",
            "com.fede.launcher.THEME_ICONPACK",
            "com.dlto.atom.launcher.THEME",
            "ginlemon.smartlauncher.THEMES",
        )
        val CATEGORIES = listOf(
            "com.anddoes.launcher.THEME",
            "com.teslacoilsw.launcher.THEME",
            "com.fede.launcher.THEME_ICONPACK",
        )
        private val JUNK_PREFIXES = listOf(
            "abc_", "material_", "mtrl_", "m3_", "design_", "notification_", "btn_",
            "common_", "googleg_", "ic_mtrl_", "tooltip_", "test_", "exo_", "avd_",
            "ic_call_", "navigation_", "preference_", "compat_", "shape_", "ripple_",
            "selector_", "bg_", "ic_arrow_", "ic_clear_", "ic_search_", "ic_m3_",
        )

        /** "ComponentInfo{pkg/act}" -> "pkg/pkg.act" */
        fun componentKey(raw: String?): String? {
            if (raw == null) return null
            val inner = raw.substringAfter('{', "").substringBefore('}', "")
            val slash = inner.indexOf('/')
            if (slash <= 0) return null
            val pkg = inner.substring(0, slash)
            var act = inner.substring(slash + 1)
            if (act.startsWith(".")) act = pkg + act
            return "$pkg/$act"
        }
    }
}
