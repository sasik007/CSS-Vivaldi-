package pl.iconchanger

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class IconPickerActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_PKG = "pkg"
        const val EXTRA_ACTIVITY = "activity"
        const val EXTRA_LABEL = "label"
        private const val ICON_SIZE = 256
    }

    private lateinit var appPkg: String
    private lateinit var appActivity: String
    private lateinit var appLabel: String
    private lateinit var manager: IconPackManager
    private lateinit var store: ChoiceStore

    private lateinit var preview: ImageView
    private lateinit var saveButton: MaterialButton
    private lateinit var shapeButton: MaterialButton
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var unlisted: MaterialSwitch

    private var packs: List<IconPack> = emptyList()
    private var currentPack: IconPack? = null
    private var selected: Bitmap? = null
    private var loadJob: Job? = null
    private val adapter = IconAdapter()

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { decodeSquare(uri) }
            if (bmp != null) { adapter.selectedKey = null; select(bmp) }
            else Toast.makeText(this@IconPickerActivity, "Nie udało się wczytać obrazu", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_picker)
        appPkg = intent.getStringExtra(EXTRA_PKG) ?: return finish()
        appActivity = intent.getStringExtra(EXTRA_ACTIVITY) ?: return finish()
        appLabel = intent.getStringExtra(EXTRA_LABEL) ?: appPkg
        manager = IconPackManager(this)
        store = ChoiceStore(this)

        preview = findViewById(R.id.preview)
        saveButton = findViewById(R.id.save)
        shapeButton = findViewById(R.id.shapeBtn)
        status = findViewById(R.id.status)
        progress = findViewById(R.id.progress)
        unlisted = findViewById(R.id.unlisted)
        val tabs = findViewById<TabLayout>(R.id.packs)
        val grid = findViewById<RecyclerView>(R.id.grid)

        findViewById<TextView>(R.id.appName).text = appLabel
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        try {
            findViewById<ImageView>(R.id.original)
                .setImageDrawable(packageManager.getActivityIcon(ComponentName(appPkg, appActivity)))
        } catch (e: Exception) { /* brak */ }
        if (store.has(appPkg)) preview.setImageBitmap(store.loadShaped(appPkg))
        updateShapeButton()

        val span = (resources.configuration.screenWidthDp / 80).coerceAtLeast(3)
        grid.layoutManager = GridLayoutManager(this, span)
        grid.adapter = adapter

        findViewById<TextInputEditText>(R.id.search).doAfterTextChanged {
            adapter.filter(it?.toString().orEmpty())
        }
        findViewById<View>(R.id.gallery).setOnClickListener { pickImage.launch("image/*") }
        saveButton.setOnClickListener { selected?.let { applyIcon(it) } }
        shapeButton.setOnClickListener {
            PackFlow.chooseShape(this) { shape ->
                updateShapeButton()
                val src = selected ?: store.load(appPkg)
                src?.let { preview.setImageBitmap(IconShaper.apply(it, shape)) }
            }
        }
        unlisted.setOnCheckedChangeListener { _, _ -> currentPack?.let { loadPack(it) } }

        lifecycleScope.launch {
            packs = withContext(Dispatchers.IO) { manager.installedPacks() }
            if (packs.isEmpty()) {
                status.text = "Brak zainstalowanych paczek ikon. Możesz wybrać obraz z Galerii."
                tabs.isVisible = false
                unlisted.isVisible = false
                return@launch
            }
            tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
                override fun onTabSelected(tab: TabLayout.Tab) { loadPack(packs[tab.position]) }
                override fun onTabUnselected(tab: TabLayout.Tab) {}
                override fun onTabReselected(tab: TabLayout.Tab) {}
            })
            packs.forEach { tabs.addTab(tabs.newTab().setText(it.label)) }
        }
    }

    private fun updateShapeButton() {
        shapeButton.text = "Kształt: ${ShapeSettings.get(this).label.substringBefore(" (")}  ✎"
    }

    private fun loadPack(pack: IconPack) {
        currentPack = pack
        loadJob?.cancel()
        progress.isVisible = true
        status.text = "Wczytywanie ${pack.label}…"
        adapter.setItems(pack.packageName, emptyList(), null)
        val includeUnlisted = unlisted.isChecked
        loadJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val data = manager.loadPack(pack.packageName, includeUnlisted)
                    val match = manager.findMatch(
                        data, appPkg, Apps.launcherActivities(this@IconPickerActivity, appPkg)
                    )
                    // ikona przypisana tej aplikacji przez paczkę – na początek listy
                    val icons = if (match == null) data.icons else {
                        val (m, rest) = data.icons.partition { it.name == match }
                        m + rest
                    }
                    Triple(icons, match, data.icons.count { !it.listed })
                }
            }
            progress.isVisible = false
            result.onSuccess { (icons, match, extra) ->
                adapter.setItems(pack.packageName, icons, match)
                status.text = buildString {
                    append("${icons.size} ikon")
                    if (extra > 0) append(" • $extra ukrytych w OxygenOS")
                    if (match != null) append(" • ★ = pasuje do tej aplikacji")
                }
            }.onFailure {
                status.text = "Nie udało się wczytać paczki: ${it.message}"
            }
        }
    }

    private fun select(bmp: Bitmap) {
        selected = bmp
        preview.setImageBitmap(IconShaper.apply(bmp, ShapeSettings.get(this)))
        saveButton.isEnabled = true
        saveButton.text = "✔ Zmień ikonę"
        confirm(bmp)
    }

    /** Okno potwierdzenia od razu po dotknięciu ikony. */
    private fun confirm(bmp: Bitmap) {
        val shape = ShapeSettings.get(this)
        val size = (112 * resources.displayMetrics.density).toInt()
        val image = ImageView(this).apply {
            setImageBitmap(IconShaper.apply(bmp, shape))
            layoutParams = LinearLayout.LayoutParams(size, size)
        }
        val box = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(0, size / 5, 0, 0)
            addView(image)
        }
        AlertDialog.Builder(this)
            .setTitle("Zmienić ikonę „$appLabel”?")
            .setView(box)
            .setPositiveButton("Zmień ikonę") { _, _ -> applyIcon(bmp) }
            .setNeutralButton("Kształt") { _, _ ->
                PackFlow.chooseShape(this) {
                    updateShapeButton()
                    preview.setImageBitmap(IconShaper.apply(bmp, it))
                    confirm(bmp)
                }
            }
            .setNegativeButton("Inna", null)
            .show()
    }

    private fun applyIcon(bmp: Bitmap) {
        store.save(appPkg, bmp)
        saveButton.isEnabled = false
        PackFlow.buildAndInstall(this) { saveButton.isEnabled = true }
    }

    private fun decodeSquare(uri: Uri): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0) return null
        var sample = 1
        while (minOf(opts.outWidth, opts.outHeight) / (sample * 2) >= ICON_SIZE) sample *= 2
        val src = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val side = minOf(src.width, src.height)
        val left = (src.width - side) / 2
        val top = (src.height - side) / 2
        val out = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(
            src, Rect(left, top, left + side, top + side), Rect(0, 0, ICON_SIZE, ICON_SIZE), null
        )
        return out
    }

    private inner class IconAdapter : RecyclerView.Adapter<IconAdapter.VH>() {
        private var packPkg = ""
        private var all: List<PackIcon> = emptyList()
        private var shown: List<PackIcon> = emptyList()
        private var query = ""
        private var match: String? = null
        var selectedKey: String? = null
            set(value) { field = value; notifyDataSetChanged() }

        fun setItems(pkg: String, items: List<PackIcon>, match: String?) {
            packPkg = pkg; all = items; this.match = match; filter(query)
        }

        fun filter(q: String) {
            query = q.trim().lowercase().replace(' ', '_')
            shown = if (query.isEmpty()) all else all.filter { it.name.lowercase().contains(query) }
            notifyDataSetChanged()
        }

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.icon)
            val name: TextView = v.findViewById(R.id.name)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_icon, parent, false))

        override fun getItemCount() = shown.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val item = shown[position]
            val pkg = packPkg
            val key = "pack:$pkg:${item.resId}"
            h.name.text = if (item.name == match) "★ ${item.name}" else item.name
            if (key == selectedKey) h.itemView.setBackgroundResource(R.drawable.bg_selected)
            else h.itemView.background = null
            IconLoader.load(h.icon, lifecycleScope, key) { manager.loadBitmap(pkg, item.resId, 144) }
            h.itemView.setOnClickListener {
                selectedKey = key
                lifecycleScope.launch {
                    val bmp = withContext(Dispatchers.IO) { manager.loadBitmap(pkg, item.resId, ICON_SIZE) }
                    if (bmp != null) select(bmp)
                    else Toast.makeText(this@IconPickerActivity, "Nie da się wczytać tej grafiki", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
