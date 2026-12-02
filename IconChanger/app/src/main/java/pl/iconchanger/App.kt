package pl.iconchanger

import android.app.Application
import android.content.Context
import com.google.android.material.color.DynamicColors

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // kolory aplikacji dopasowane do tapety (Material You, Android 12+)
        DynamicColors.applyToActivitiesIfAvailable(this)
    }
}

/** Ulubione i ostatnio użyte ikony („pakiet|nazwa”) oraz ustawienia siatki. */
class IconPrefs(c: Context) {
    private val p = c.getSharedPreferences("icons", Context.MODE_PRIVATE)

    private fun list(key: String) =
        p.getString(key, "").orEmpty().split('\n').filter { it.isNotBlank() }

    private fun save(key: String, l: List<String>) =
        p.edit().putString(key, l.joinToString("\n")).apply()

    fun favorites() = list("fav")
    fun isFav(k: String) = k in favorites()
    fun toggleFav(k: String): Boolean {
        val l = favorites().toMutableList()
        val now = if (l.remove(k)) false else { l.add(0, k); true }
        save("fav", l)
        return now
    }

    fun recent() = list("recent")
    fun addRecent(k: String) = save("recent", (listOf(k) + recent().filter { it != k }).take(60))

    var columns: Int
        get() = p.getInt("cols", 5)
        set(v) = p.edit().putInt("cols", v).apply()

    companion object {
        fun key(i: PackIcon) = "${i.pack}|${i.name}"
    }
}
