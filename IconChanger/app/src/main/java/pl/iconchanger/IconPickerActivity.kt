package pl.iconchanger

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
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
    private lateinit var manager: IconPackManager
    private lateinit var store: ChoiceStore

    private lateinit var preview: ImageView
    private lateinit var saveButton: Button
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var unlisted: CheckBox

    private var packs: List<IconPack> = emptyList()
    private var currentPack: IconPack? = null
    private var selected: Bitmap? = null
    private var loadJob: Job? = null
    private var pickMode = false
    private var selectedRes: Pair<String, String>? = null
    private val adapter = IconAdapter()

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { decodeSquare(uri) }
            if (bmp != null) { adapter.selectedKey = null; selectedRes = null; select(bmp) }
            else Toast.makeText(this@IconPickerActivity, "Nie udało się wczytać obrazu", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_picker)
        // Tryb wybieraka dla launchera: OxygenOS (lub inny launcher) otwiera nas z „Edytuj”
        pickMode = intent.getStringExtra(EXTRA_PKG) == null
        appPkg = intent.getStringExtra(EXTRA_PKG) ?: ""
        appActivity = intent.getStringExtra(EXTRA_ACTIVITY) ?: ""
        title = if (pickMode) "Wybierz ikonę" else intent.getStringExtra(EXTRA_LABEL) ?: appPkg
        manager = IconPackManager(this)
        store = ChoiceStore(this)

        preview = findViewById(R.id.preview)
        saveButton = findViewById(R.id.save)
        status = findViewById(R.id.status)
        progress = findViewById(R.id.progress)
        unlisted = findViewById(R.id.unlisted)
        val original = findViewById<ImageView>(R.id.original)
        val spinner = findViewById<Spinner>(R.id.packs)
        val grid = findViewById<RecyclerView>(R.id.grid)

        if (pickMode) original.isVisible = false
        else try {
            original.setImageDrawable(packageManager.getActivityIcon(ComponentName(appPkg, appActivity)))
        } catch (e: Exception) { /* brak */ }
        if (!pickMode && store.has(appPkg)) preview.setImageBitmap(store.loadShaped(appPkg))

        val span = (resources.configuration.screenWidthDp / 78).coerceAtLeast(3)
        grid.layoutManager = GridLayoutManager(this, span)
        grid.adapter = adapter

        findViewById<EditText>(R.id.search).doAfterTextChanged { adapter.filter(it?.toString().orEmpty()) }
        findViewById<Button>(R.id.gallery).setOnClickListener { pickImage.launch("image/*") }
        saveButton.setOnClickListener { selected?.let { applyIcon(it) } }
        unlisted.setOnCheckedChangeListener { _, _ -> currentPack?.let { loadPack(it) } }

        lifecycleScope.launch {
            packs = withContext(Dispatchers.IO) { manager.installedPacks() }
            if (packs.isEmpty()) {
                status.text = "Brak zainstalowanych paczek ikon. Możesz wybrać obraz z galerii."
                spinner.isVisible = false
                unlisted.isVisible = false
                return@launch
            }
            spinner.adapter = ArrayAdapter(
                this@IconPickerActivity,
                android.R.layout.simple_spinner_dropdown_item,
                packs.map { it.label }
            )
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    loadPack(packs[pos])
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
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
                    val match = if (pickMode) null else manager.findMatch(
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
                    if (extra > 0) append(" (w tym $extra nieopisanych przez paczkę)")
                    if (match != null) append(" • pierwsza = ikona przypisana tej aplikacji")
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
        saveButton.text = if (pickMode) "✔ Zastosuj" else "✔ Zatwierdź i zmień ikonę"
        confirm(bmp)
    }

    /** Okno potwierdzenia od razu po dotknięciu ikony. */
    private fun confirm(bmp: Bitmap) {
        val size = (96 * resources.displayMetrics.density).toInt()
        val shape = ShapeSettings.get(this)
        val image = ImageView(this).apply {
            setImageBitmap(IconShaper.apply(bmp, shape))
            layoutParams = android.widget.LinearLayout.LayoutParams(size, size)
        }
        val box = android.widget.LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER
            setPadding(0, size / 4, 0, 0)
            addView(image)
        }
        AlertDialog.Builder(this)
            .setTitle(if (pickMode) "Zastosować tę ikonę?" else "Ustawić tę ikonę dla „$title”?")
            .setView(box)
            .setPositiveButton(if (pickMode) "Zastosuj" else "Zmień ikonę") { _, _ -> applyIcon(bmp) }
            .setNeutralButton("Kształt: ${shape.label.substringBefore(" (")}") { _, _ ->
                PackFlow.chooseShape(this) {
                    preview.setImageBitmap(IconShaper.apply(bmp, it))
                    confirm(bmp)
                }
            }
            .setNegativeButton("Inna", null)
            .show()
    }

    private fun applyIcon(bmp: Bitmap) {
        if (pickMode) {
            returnToLauncher(bmp)
            return
        }
        store.save(appPkg, bmp)
        saveButton.isEnabled = false
        PackFlow.buildAndInstall(this) { saveButton.isEnabled = true }
    }

    /** Odpowiedź dla launchera wg standardu ADW/Nova (ACTION_PICK_ICON). */
    @Suppress("DEPRECATION")
    private fun returnToLauncher(bmp: Bitmap) {
        val small = Bitmap.createScaledBitmap(bmp, 192, 192, true)
        val data = Intent().putExtra("icon", small)
        selectedRes?.let { (pkg, name) ->
            val res = Intent.ShortcutIconResource()
            res.packageName = pkg
            res.resourceName = "$pkg:drawable/$name"
            data.putExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE, res)
        }
        // obraz także jako plik – dla launcherów, które czytają Uri
        try {
            val dir = java.io.File(cacheDir, "picked").apply { mkdirs() }
            val f = java.io.File(dir, "icon.png")
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (e: Exception) { /* nieważne */ }
        setResult(RESULT_OK, data)
        finish()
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
            h.itemView.setBackgroundColor(
                if (key == selectedKey) ContextCompat.getColor(this@IconPickerActivity, R.color.selected) else 0
            )
            IconLoader.load(h.icon, lifecycleScope, key) { manager.loadBitmap(pkg, item.resId, 144) }
            h.itemView.setOnClickListener {
                selectedKey = key
                selectedRes = pkg to item.name
                lifecycleScope.launch {
                    val bmp = withContext(Dispatchers.IO) { manager.loadBitmap(pkg, item.resId, ICON_SIZE) }
                    if (bmp != null) select(bmp)
                    else Toast.makeText(this@IconPickerActivity, "Nie da się wczytać tej grafiki", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

}
