@file:Suppress("DEPRECATION")

package app.nasanywhere

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.MimeTypeMap
import android.widget.*
import androidx.core.content.FileProvider
import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMBApiException
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var credentials: Credentials
    private var nas: Nas? = null
    private var share: String? = null
    private var path = ""
    private var entries = listOf<Entry>()
    private var list: ListView? = null
    private var spinner: ProgressBar? = null
    private var empty: TextView? = null
    @Volatile private var cancelled = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        credentials = Credentials(this)
        File(cacheDir, "open").deleteRecursively()
        val password = if (credentials.saved) credentials.password() else null
        if (password != null) connect(credentials.host, credentials.user, password) else showLogin()
    }

    override fun onDestroy() {
        cancelled = true
        nas?.let { n -> worker.execute { n.close() } }
        worker.shutdown()
        super.onDestroy()
    }

    // ---- Sign in ----

    private fun showLogin() {
        list = null
        title = "NAS Anywhere"
        val pad = dp(20)
        fun field(hint: String, value: String, type: Int) =
            EditText(this).apply { this.hint = hint; setText(value); inputType = type; setSingleLine() }
        val host = field("NAS address", credentials.host, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val user = field("User name (blank = guest)", credentials.user, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val pass = field("Password", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val button = Button(this).apply {
            text = "Connect"
            setOnClickListener {
                val h = host.text.toString().trim()
                if (h.isEmpty()) host.error = "Enter the NAS address"
                else connect(h, user.text.toString().trim(), pass.text.toString())
            }
        }
        val help = TextView(this).apply {
            text = "Use the user name and password from the NAS dashboard (Users page).\n\n" +
                "Away from home, turn on Tailscale first. The address stays the same."
            setPadding(0, pad, 0, 0)
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            listOf(host, user, pass, button, help).forEach { addView(it) }
        }
        setContentView(ScrollView(this).apply { addView(column) })
        invalidateOptionsMenu()
    }

    private fun connect(host: String, user: String, password: String) {
        nas?.let { old -> worker.execute { old.close() } }
        nas = Nas(host, user, password)
        share = null
        path = ""
        showBrowser()
        load { credentials.save(host, user, password) }
    }

    // ---- Browse ----

    private fun showBrowser() {
        val lv = ListView(this)
        val bar = ProgressBar(this)
        val none = TextView(this).apply { text = "Nothing here"; visibility = View.GONE }
        val center = FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER)
        setContentView(FrameLayout(this).apply {
            addView(lv, FrameLayout.LayoutParams(-1, -1))
            addView(bar, center)
            addView(none, FrameLayout.LayoutParams(center))
        })
        list = lv; spinner = bar; empty = none
        lv.setOnItemClickListener { _, _, i, _ -> entries.getOrNull(i)?.let(::tap) }
        lv.setOnItemLongClickListener { _, _, i, _ ->
            entries.getOrNull(i)?.takeIf { !it.isDir }?.let(::save)
            true
        }
    }

    private fun load(onSuccess: () -> Unit = {}) {
        val n = nas ?: return
        val s = share
        val p = path
        title = if (s == null) "Shares" else p.substringAfterLast('\\').ifEmpty { s }
        entries = emptyList()
        list?.adapter = null
        spinner?.visibility = View.VISIBLE
        empty?.visibility = View.GONE
        invalidateOptionsMenu()
        worker.execute {
            val result = runCatching { n.retrying { if (s == null) n.listShares() else n.list(s, p) } }
            ui {
                // The person may have moved on while this was loading.
                if (n !== nas || s != share || p != path) return@ui
                spinner?.visibility = View.GONE
                result.onSuccess { show(it); onSuccess() }.onFailure { failed(it) }
            }
        }
    }

    private fun show(items: List<Entry>) {
        entries = items
        empty?.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        list?.adapter = object : ArrayAdapter<Entry>(this, android.R.layout.simple_list_item_2, android.R.id.text1, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val e = items[position]
                val v = super.getView(position, convertView, parent)
                v.findViewById<TextView>(android.R.id.text1).text = (if (e.isDir) "📁  " else "📄  ") + e.name
                v.findViewById<TextView>(android.R.id.text2).text = when {
                    e.isDir -> if (share == null) "Share" else "Folder"
                    else -> Formatter.formatFileSize(context, e.size) + "  ·  " +
                        DateUtils.formatDateTime(context, e.modified, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR)
                }
                return v
            }
        }
    }

    private fun tap(e: Entry) {
        when {
            share == null -> { share = e.name; path = ""; load() }
            e.isDir -> { path = Nas.join(path, e.name); load() }
            else -> AlertDialog.Builder(this).setTitle(e.name)
                .setMessage(Formatter.formatFileSize(this, e.size))
                .setPositiveButton("Open") { _, _ -> open(e) }
                .setNeutralButton("Save to phone") { _, _ -> save(e) }
                .setNegativeButton("Cancel", null).show()
        }
    }

    private fun up() {
        if (path.isEmpty()) share = null else path = path.substringBeforeLast('\\', "")
        load()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (list != null && share != null) up() else super.onBackPressed()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (list == null) return true
        if (share != null) {
            menu.add(0, UPLOAD, 0, "Upload").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            menu.add(0, NEW_FOLDER, 1, "New folder")
        }
        menu.add(0, REFRESH, 2, "Refresh")
        menu.add(0, SIGN_OUT, 3, "Sign out")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            UPLOAD -> startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), UPLOAD
            )
            NEW_FOLDER -> newFolder()
            REFRESH -> load()
            SIGN_OUT -> {
                credentials.forgetPassword()
                nas?.let { n -> worker.execute { n.close() } }
                nas = null
                showLogin()
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    private fun newFolder() {
        val n = nas ?: return
        val s = share ?: return
        val dir = path
        val name = EditText(this).apply { hint = "Folder name"; setSingleLine() }
        AlertDialog.Builder(this).setTitle("New folder").setView(name)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Create") { _, _ ->
                val text = name.text.toString().trim()
                if (text.isEmpty() || text.any { it in "\\/:*?\"<>|" }) toast("That name isn't allowed")
                else worker.execute {
                    val r = runCatching { n.retrying { n.check(s) }; n.mkdir(s, Nas.join(dir, text)) }
                    ui { r.onSuccess { load() }.onFailure { toast(explain(it)) } }
                }
            }.show()
    }

    // ---- Transfers ----

    private fun open(e: Entry) {
        val s = share ?: return
        val remote = Nas.join(path, e.name)
        val local = File(File(cacheDir, "open").apply { mkdirs() }, File(e.name).name)
        transfer("Opening ${e.name}", e.size, { n, progress ->
            try { local.outputStream().use { n.download(s, remote, it, progress) } }
            catch (x: Exception) { local.delete(); throw x }
        }) {
            val uri = FileProvider.getUriForFile(this, "app.nasanywhere.files", local)
            try {
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime(e.name))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (_: ActivityNotFoundException) { toast("No app on this phone opens this file type") }
        }
    }

    private fun save(e: Entry) {
        val s = share ?: return
        val remote = Nas.join(path, e.name)
        transfer("Saving ${e.name}", e.size, { n, progress ->
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, e.name)
                put(MediaStore.Downloads.MIME_TYPE, mime(e.name))
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/NAS Anywhere")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Can't write to Downloads")
            try {
                (contentResolver.openOutputStream(uri) ?: throw IOException("Can't write to Downloads"))
                    .use { n.download(s, remote, it, progress) }
                contentResolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            } catch (x: Exception) { contentResolver.delete(uri, null, null); throw x }
        }) { toast("Saved in Downloads/NAS Anywhere") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request != UPLOAD || result != RESULT_OK || data == null) return
        val s = share ?: return
        val dir = path
        val clip = data.clipData
        val uris = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data.data)
        val files = uris.map { it to describe(it) }
        val total = if (files.any { it.second.second < 0 }) -1L else files.sumOf { it.second.second }
        transfer("Uploading ${files.size} file(s)", total, { n, progress ->
            var before = 0L
            for ((uri, info) in files) {
                var sent = 0L
                (contentResolver.openInputStream(uri) ?: throw IOException("Can't read ${info.first}")).use {
                    n.upload(s, dir, info.first, it) { b -> sent = b; progress(before + b) }
                }
                before += sent
            }
        }, always = { load() }) { toast("Upload finished") }
    }

    /** Name and size (-1 if unknown) of a picked file. */
    private fun describe(uri: Uri): Pair<String, Long> {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val name = (c.getString(0) ?: "upload").map { if (it in "\\/:*?\"<>|") '_' else it }.joinToString("")
                return name to (if (c.isNull(1)) -1L else c.getLong(1))
            }
        }
        return "upload" to -1L
    }

    private fun transfer(
        label: String, size: Long, work: (Nas, (Long) -> Unit) -> Unit,
        always: () -> Unit = {}, done: () -> Unit
    ) {
        val n = nas ?: return
        val s = share ?: return
        cancelled = false
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            isIndeterminate = size <= 0
            setPadding(dp(24), dp(16), dp(24), 0)
        }
        val dialog = AlertDialog.Builder(this).setTitle(label).setView(bar).setCancelable(false)
            .setNegativeButton("Cancel") { _, _ -> cancelled = true }.show()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        worker.execute {
            var shown = 0L
            val r = runCatching {
                // Reconnect if needed first; the transfer itself isn't retried, which could duplicate uploads.
                n.retrying { n.check(s) }
                work(n) { bytes ->
                    if (cancelled) throw Cancelled()
                    val now = System.currentTimeMillis()
                    if (size > 0 && now - shown > 200) {
                        shown = now
                        ui { bar.progress = (bytes * 1000 / size).toInt() }
                    }
                }
            }
            ui {
                dialog.dismiss()
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                always()
                r.onSuccess { done() }.onFailure { toast(if (cancelled) "Cancelled" else explain(it)) }
            }
        }
    }

    private class Cancelled : IOException("Cancelled")

    // ---- Helpers ----

    private fun failed(e: Throwable) {
        AlertDialog.Builder(this).setTitle("Couldn't connect").setMessage(explain(e))
            .setPositiveButton("Try again") { _, _ -> load() }
            .setNegativeButton(if (share == null) "Sign in" else "Back") { _, _ -> if (share == null) showLogin() else up() }
            .setCancelable(false).show()
    }

    private fun explain(e: Throwable): String {
        android.util.Log.w("NasAnywhere", e)
        val causes = generateSequence(e) { it.cause }.take(10).toList()
        val status = causes.filterIsInstance<SMBApiException>().firstOrNull()?.status
        return when {
            status == NtStatus.STATUS_LOGON_FAILURE -> "Wrong user name or password."
            status == NtStatus.STATUS_ACCESS_DENIED -> "This user isn't allowed to do that on the NAS."
            status != null -> "The NAS answered: $status"
            causes.any { it is java.net.SocketException || it is java.net.SocketTimeoutException || it is java.util.concurrent.TimeoutException || it is java.net.UnknownHostException } ->
                "Can't reach the NAS. At home, check Wi-Fi. Away from home, check that Tailscale is on and that your home PC is running."
            else -> causes.last().message ?: causes.last().javaClass.simpleName
        }
    }

    private fun mime(name: String) =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"

    private fun ui(block: () -> Unit) = runOnUiThread { if (!isDestroyed && !isFinishing) block() }
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private companion object { const val UPLOAD = 1; const val NEW_FOLDER = 2; const val REFRESH = 3; const val SIGN_OUT = 4 }
}
