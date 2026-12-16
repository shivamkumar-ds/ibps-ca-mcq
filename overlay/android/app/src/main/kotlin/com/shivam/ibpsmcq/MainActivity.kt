package com.shivam.ibpsmcq

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

// IBPS CA MCQ: the whole app is one offline page (assets/index.html) shown in a WebView.
// New versions come from this repo's GitHub Releases and are downloaded and installed inside the app.
class MainActivity : Activity() {
    companion object {
        const val REPO = "shivamkumar-ds/ibps-ca-mcq"
        const val PICK_BACKUP = 4711
    }

    private lateinit var web: WebView
    private lateinit var topBar: View
    private lateinit var bottomBar: View
    private var updateBusy = false
    private var lastUpdateCheck = 0L
    private var pendingApk: File? = null
    private var installerLaunched = false
    private var permDialog: AlertDialog? = null
    private var promptDialog: AlertDialog? = null
    private var pendingTag = ""
    private var installTries = 0
    private val prefs by lazy { getSharedPreferences("updates", Context.MODE_PRIVATE) }
    @Volatile private var pendingBackup = ""

    /** Lets the page (Home → "Check for updates") talk to the app. */
    inner class Bridge {
        @JavascriptInterface
        fun checkUpdate() {
            runOnUiThread { checkUpdate(true) }
        }

        @JavascriptInterface
        fun version(): String = myVersion()

        /** The page tells the app its header and bottom-bar colours (light / dark theme), so the phone's bars match. */
        @JavascriptInterface
        fun setBars(top: String, bottom: String, darkIcons: Boolean) {
            runOnUiThread { applyBars(top, bottom, darkIcons) }
        }

        /** Keeps a second copy of the progress in the app's own file, so it survives even if the page storage is lost. */
        @JavascriptInterface
        fun saveState(json: String) {
            try {
                val f = File(filesDir, "progress.json")
                val t = File(filesDir, "progress.tmp")
                t.writeText(json)
                if (!t.renameTo(f)) { f.writeText(json); t.delete() }
            } catch (e: Exception) {}
        }

        @JavascriptInterface
        fun loadState(): String = try {
            val f = File(filesDir, "progress.json")
            if (f.exists()) f.readText() else ""
        } catch (e: Exception) { "" }

        /** Copies text (used for the progress backup) to the phone's clipboard. */
        @JavascriptInterface
        fun copyText(text: String) {
            runOnUiThread {
                val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("IBPS CA MCQ backup", text))
            }
        }

        /** Opens Android's share sheet with the backup text (WhatsApp, Notes, Drive, etc.). */
        @JavascriptInterface
        fun shareText(text: String) {
            runOnUiThread {
                val i = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                startActivity(Intent.createChooser(i, "Share backup"))
            }
        }

        /** Saves the backup as a small file and opens the share sheet, so it goes as a document (Telegram, WhatsApp, Drive, email). */
        @JavascriptInterface
        fun shareBackupFile(text: String, name: String) {
            runOnUiThread {
                try {
                    val dir = File(cacheDir, "updates/backup")
                    dir.mkdirs()
                    dir.listFiles()?.forEach { it.delete() }
                    val f = File(dir, name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
                    f.writeText(text)
                    val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.updates", f)
                    val i = Intent(Intent.ACTION_SEND)
                    i.type = "text/plain"
                    i.putExtra(Intent.EXTRA_STREAM, uri)
                    i.clipData = android.content.ClipData.newRawUri("backup", uri)
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    startActivity(Intent.createChooser(i, "Send backup file"))
                } catch (e: Exception) {
                    toast("Could not make the backup file")
                }
            }
        }

        /** Opens the phone's file picker; the chosen backup file comes back in onActivityResult. */
        @JavascriptInterface
        fun pickBackupFile() {
            runOnUiThread {
                val open = Intent(Intent.ACTION_OPEN_DOCUMENT)
                open.type = "*/*"
                open.addCategory(Intent.CATEGORY_OPENABLE)
                try {
                    startActivityForResult(open, PICK_BACKUP)
                } catch (e: Exception) {
                    val get = Intent(Intent.ACTION_GET_CONTENT)
                    get.type = "*/*"
                    get.addCategory(Intent.CATEGORY_OPENABLE)
                    try {
                        startActivityForResult(get, PICK_BACKUP)
                    } catch (e2: Exception) {
                        toast("No file manager found")
                    }
                }
            }
        }

        /** The page asks for a picked backup file when it is ready (also after Android restarted the app). */
        @JavascriptInterface
        fun takePendingBackup(): String {
            val t = pendingBackup
            pendingBackup = ""
            return t
        }
    }

    /** Reads the backup file the user picked and hands its text to the page, which asks before restoring. */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_BACKUP) return
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) {
            toast("No file chosen")
            return
        }
        toast("Reading the backup file…")
        thread {
            val text = try {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
            } catch (e: Exception) {
                ""
            }
            runOnUiThread {
                if (text.isEmpty()) {
                    toast("Could not read that file")
                } else {
                    // kept until the page takes it, so it is not lost if the page is still loading
                    pendingBackup = text
                    web.evaluateJavascript("window.takeBackupFile && window.takeBackupFile()", null)
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.parseColor("#F3F5FA"))

        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#F3F5FA"))
        web.overScrollMode = View.OVER_SCROLL_NEVER      // no stretch / glow at the ends, like a native app
        web.isVerticalScrollBarEnabled = false
        web.isHorizontalScrollBarEnabled = false
        root.addView(web, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        // coloured strips behind the status bar and navigation bar (used when Android draws edge-to-edge)
        topBar = View(this)
        topBar.setBackgroundColor(Color.parseColor("#1B2A6B"))
        root.addView(topBar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 0, Gravity.TOP))
        bottomBar = View(this)
        bottomBar.setBackgroundColor(Color.WHITE)
        root.addView(bottomBar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM))
        setContentView(root)
        applyBars("#1B2A6B", "#FFFFFF", true)

        // Android 15+ draws apps edge-to-edge: keep the page clear of the status and navigation bars.
        root.setOnApplyWindowInsetsListener { _, insets ->
            val e = edges(insets)
            val lp = web.layoutParams as FrameLayout.LayoutParams
            lp.setMargins(e[0], e[1], e[2], e[3])
            web.layoutParams = lp
            topBar.layoutParams.height = e[1]
            topBar.requestLayout()
            bottomBar.layoutParams.height = e[3]
            bottomBar.requestLayout()
            insets
        }

        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true      // lets the app remember your edited rates
        s.textZoom = 100                // ignore the phone's font-size setting so the layout stays intact
        s.setSupportZoom(false)
        web.addJavascriptInterface(Bridge(), "Android")

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.scheme == "http" || u.scheme == "https") {
                    try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) {}
                    return true
                }
                return false
            }
        }

        if (savedInstanceState != null) web.restoreState(savedInstanceState)
        else web.loadUrl("file:///android_asset/index.html")

        checkUpdate(false)
    }

    /** left, top, right, bottom space taken by the status bar, navigation bar and camera cut-out */
    @Suppress("DEPRECATION")
    private fun edges(insets: WindowInsets): IntArray {
        if (Build.VERSION.SDK_INT >= 30) {
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return intArrayOf(i.left, i.top, i.right, i.bottom)
        }
        return intArrayOf(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
            insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
    }

    /** Colours the phone's status bar and navigation bar to match the app. */
    @Suppress("DEPRECATION")
    private fun applyBars(top: String, bottom: String, darkIcons: Boolean) {
        try {
            val t = Color.parseColor(top)
            val b = Color.parseColor(bottom)
            topBar.setBackgroundColor(t)
            bottomBar.setBackgroundColor(b)
            window.statusBarColor = t
            window.navigationBarColor = b
            if (Build.VERSION.SDK_INT >= 26) {
                var f = window.decorView.systemUiVisibility
                f = f and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()          // header is dark: white status icons
                f = if (darkIcons) f or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                    else f and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
                window.decorView.systemUiVisibility = f
            }
        } catch (e: Exception) {
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        // Back from "Install unknown apps" settings / the installer → continue the update.
        val apk = pendingApk
        if (apk != null && apk.exists() && installerLaunched) {
            installerLaunched = false
            installTries++
            if (installTries >= 2) showInstallHelp(pendingTag) else showInstallPrompt(apk)
        } else if (apk != null && apk.exists()) {
            installApk(apk)
        } else if (!updateBusy && System.currentTimeMillis() - lastUpdateCheck > 30 * 60 * 1000) {
            checkUpdate(false)
        }
    }

    override fun onDestroy() {
        permDialog?.dismiss()
        promptDialog?.dismiss()
        web.destroy()
        super.onDestroy()
    }

    // ---------- updates ----------

    private fun myVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
    } catch (e: Exception) {
        "0"
    }

    private fun buildOf(v: String): Int =
        Regex("(\\d+)\\s*$").find(v)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    private fun checkUpdate(manual: Boolean) = thread {
        lastUpdateCheck = System.currentTimeMillis()
        try {
            val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
            c.connectTimeout = 8000
            c.readTimeout = 8000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "IBPSCAMCQ")
            if (c.responseCode != 200) throw Exception("GitHub said ${c.responseCode}")
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            c.disconnect()
            val tag = j.optString("tag_name").removePrefix("v")
            var found = ""
            val list = j.optJSONArray("assets")
            if (list != null) {
                for (i in 0 until list.length()) {
                    val a = list.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) {
                        found = a.optString("browser_download_url")
                        break
                    }
                }
            }
            val apkUrl = found
            val newer = buildOf(tag) > buildOf(myVersion())
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                // a version that failed to install is not offered again automatically, only from "Check for updates"
                val skipped = !manual && prefs.getString("skipTag", "") == tag
                if (newer && apkUrl.isNotEmpty() && !skipped) {
                    if (updateBusy) return@runOnUiThread
                    updateBusy = true
                    AlertDialog.Builder(this)
                        .setTitle("Update available")
                        .setMessage("A new version of IBPS CA MCQ ($tag) is available.")
                        .setCancelable(false)
                        .setPositiveButton("Update now") { _, _ -> startUpdate(apkUrl, tag) }
                        .setNegativeButton("Later") { _, _ -> updateBusy = false }
                        .show()
                } else if (manual) {
                    toast("You have the latest version (${myVersion()})")
                }
            }
        } catch (e: Exception) {
            if (manual) runOnUiThread { toast("Couldn't check for updates: ${e.message}") }
        }
    }

    /** Downloads the new APK inside the app (with progress), then opens Android's installer. */
    private fun startUpdate(url: String, tag: String) {
        val msg = TextView(this).apply {
            text = "Downloading IBPS CA MCQ $tag…"
            setPadding(0, 0, 0, dp(12))
        }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(8))
            addView(msg)
            addView(progress)
        }
        val dlg = AlertDialog.Builder(this).setTitle("Updating IBPS CA MCQ").setView(box).setCancelable(false).show()

        thread {
            try {
                val dir = File(cacheDir, "updates").apply {
                    deleteRecursively()
                    mkdirs()
                }
                val out = File(dir, "IBPS-CA-MCQ-update.apk")
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("Accept", "application/octet-stream")
                try {
                    if (conn.responseCode !in 200..299) throw Exception("Server said ${conn.responseCode}")
                    val total = conn.contentLengthLong
                    var done = 0L
                    var lastPct = -1
                    conn.inputStream.use { input ->
                        out.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                done += n
                                val pct = if (total > 0) (done * 100 / total).toInt() else -1
                                if (pct != lastPct && pct >= 0) {
                                    lastPct = pct
                                    runOnUiThread {
                                        progress.isIndeterminate = false
                                        progress.progress = pct
                                        msg.text = "Downloading IBPS CA MCQ $tag… $pct%"
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
                runOnUiThread {
                    dlg.dismiss()
                    pendingApk = out
                    pendingTag = tag
                    installTries = 0
                    installApk(out)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    dlg.dismiss()
                    updateBusy = false
                    AlertDialog.Builder(this)
                        .setTitle("Update failed")
                        .setMessage("${e.message}\n\nCheck your internet and try again.")
                        .setPositiveButton("Retry") { _, _ -> updateBusy = true; startUpdate(url, tag) }
                        .setNegativeButton("Later", null)
                        .show()
                }
            }
        }
    }

    /** Opens Android's installer. The first time, Android asks to allow installs from IBPS CA MCQ. */
    private fun installApk(f: File) {
        permDialog?.dismiss()
        promptDialog?.dismiss()
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            permDialog = AlertDialog.Builder(this)
                .setTitle("One-time permission")
                .setMessage("Turn on \"Allow from this source\" for IBPS CA MCQ, then come back. The update will continue by itself.")
                .setPositiveButton("Open settings") { _, _ ->
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                    } catch (e: Exception) {
                        toast("Open Settings → Apps → IBPS CA MCQ → Install unknown apps")
                    }
                }
                .setCancelable(false)
                .setNegativeButton("Later") { _, _ -> pendingApk = null; updateBusy = false }
                .show()
            return
        }
        pendingApk = f   // if the person backs out of the installer, ask again on return
        installerLaunched = true
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.updates", f)
            startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            toast("Couldn't open the installer: ${e.message}")
        }
    }

    /** Shown when the person comes back from the installer without installing. */
    private fun showInstallPrompt(f: File) {
        promptDialog?.dismiss()
        promptDialog = AlertDialog.Builder(this)
            .setTitle("Finish updating")
            .setMessage("The update is downloaded. Tap Install to finish updating IBPS CA MCQ.")
            .setCancelable(false)
            .setPositiveButton("Install") { _, _ -> installApk(f) }
            .setNegativeButton("Later") { _, _ -> pendingApk = null; updateBusy = false }
            .show()
    }

    // ---------- why an update may not install ----------

    /** Shown after the installer was opened twice and the app is still the old version. */
    private fun showInstallHelp(tag: String) {
        promptDialog?.dismiss()
        pendingApk = null
        updateBusy = false
        if (tag.isNotEmpty()) prefs.edit().putString("skipTag", tag).apply()
        promptDialog = AlertDialog.Builder(this)
            .setTitle("Update not installed")
            .setMessage(
                "The update didn't install. If Android said \"App not installed\", the new version is signed with a different key from the app on your phone.\n\n" +
                "Fix it once:\n1. Settings → Share backup (send it to yourself on WhatsApp).\n" +
                "2. Uninstall IBPS CA MCQ.\n3. Install the latest IBPS-CA-MCQ.apk from GitHub Releases.\n" +
                "4. Settings → paste the backup → Restore.\n\nAfter that, updates install normally."
            )
            .setPositiveButton("Open backup") { _, _ -> web.evaluateJavascript("location.hash='settings'", null) }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
