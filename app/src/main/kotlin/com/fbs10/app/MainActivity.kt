package com.fbs10.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.PermissionRequest
import android.webkit.GeolocationPermissions
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ListView
import android.widget.Toast
import android.view.Gravity
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

data class Bookmark(var title: String, val url: String) {
    override fun toString(): String = title
}

class MainActivity : Activity() {

    private data class Blocklist(
        val id: String,
        val title: String,
        val url: String
    )

    private val blocklists = listOf(
        Blocklist("oisd", "OISD", "https://big.oisd.nl/domainswild2"),
        Blocklist("1hosts", "1Hosts Lite", "https://raw.githubusercontent.com/badmojr/1Hosts/master/Lite/domains.txt"),
        Blocklist("adguard_dns", "AdGuard DNS", "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt"),
        Blocklist("hagezi_light", "HaGeZi Light", "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/light.txt"),
        Blocklist("porn", "Porn", "https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/porn-only/hosts"),
        Blocklist("openphish", "OpenPhish (تصيد)", "https://raw.githubusercontent.com/openphish/public_feed/refs/heads/main/feed.txt")
    )

    // نطاقات أساسية مستثناة دائماً لحماية تسجيل الدخول والجلسات والتحقق الأمني.
    private val trustedLoginDomains = setOf(
        "facebook.com", "facebook.net", "fbcdn.net", "fbsbx.com",
        "messenger.com", "meta.com", "fb.com", "fb.me", "m.me",
        "instagram.com", "cdninstagram.com",
        "hcaptcha.com", "recaptcha.net", "challenges.cloudflare.com"
    )

    private val blocklistExecutor = Executors.newFixedThreadPool(2)
    // إعادة استخدام الأنماط بدلاً من إعادة ترجمتها لكل سطر في قوائم الحظر الكبيرة.
    private val whitespaceRegex = Regex("\\s+")
    private val domainRegex = Regex("[a-z0-9.-]+")
    @Volatile private var blockedDomains: Set<String> = emptySet()
    @Volatile private var blockedPhishingUrls: Set<String> = emptySet()

    private lateinit var webView: WebView
    private lateinit var prefs: SharedPreferences
    private val bookmarksList = mutableListOf<Bookmark>()

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private val FILE_CHOOSER_REQUEST_CODE = 1001
    private val PERMISSION_REQUEST_CODE = 2002
    private val CAMERA_PERMISSION_REQUEST_CODE = 2003
    private val LOCATION_PERMISSION_REQUEST_CODE = 2004
    private var pendingWebPermissionRequest: PermissionRequest? = null
    private var pendingGeolocationOrigin: String? = null
    private var pendingGeolocationCallback: GeolocationPermissions.Callback? = null

    private var isAdBlockEnabled = false
    private var isMediaBlocked = false
    private var defaultUserAgent: String? = null

    private val desktopUserAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    
    // الخيارات التسعة كاملة
    private var hideSponsored = false
    private var hideSuggestions = false
    private var hidePeopleYouMayKnow = false
    private var hideReels = false
    private var hideStories = false
    private var hidePagesYouMayLike = false
    private var hideUnfollowedGroups = false
    private var hideVerifiedPosts = false
    private var hideUnfollowedAccounts = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        try {
            setContentView(R.layout.activity_main)

            prefs = getSharedPreferences("FBS10_SETTINGS", Context.MODE_PRIVATE)
            loadSavedSettings()
            loadBlocklistsFromStorage()
            loadBookmarksFromStorage()

            webView = findViewById(R.id.webView)
            webView.setBackgroundColor(Color.BLACK)
            configureWebView()

            checkAndRequestStoragePermissions()

            val btnAdblock: ImageButton = findViewById(R.id.btn_adblock)
            val btnTools: ImageButton = findViewById(R.id.btn_tools)
            val btnBlockMedia: ImageButton = findViewById(R.id.btn_block_media)
            val btnStarGreen: ImageButton = findViewById(R.id.btn_star_green)
            val btnStarA: ImageButton = findViewById(R.id.btn_star_a)
            val btnShare: ImageButton = findViewById(R.id.btn_share)
            val btnNotifications: ImageButton = findViewById(R.id.btn_notifications)
            val btnMenu: ImageButton = findViewById(R.id.btn_menu)

            // 1. إخفاء الصور وإظهارها فوراً دون إعادة تحميل الصفحة
            btnBlockMedia.setOnClickListener {
                isMediaBlocked = !isMediaBlocked
                saveSetting("isMediaBlocked", isMediaBlocked)
                applyMediaVisibility()
                showToast(if (isMediaBlocked) "تم إخفاء الصور" else "تم إظهار الصور")
            }

            // 2. زر إضافة للمفضلة
            btnStarGreen.setOnClickListener {
                val currentUrl = webView.url ?: ""
                val currentTitle = webView.title ?: currentUrl
                if (currentUrl.isNotEmpty()) {
                    bookmarksList.add(Bookmark(currentTitle, currentUrl))
                    saveBookmarksToStorage()
                    showToast("تمت إضافة الصفحة للمفضلة")
                }
            }

            // 3. زر عرض المفضلات
            btnStarA.setOnClickListener {
                showBookmarksDialog()
            }

            // 4. فتح إعدادات مانع الإعلانات وقوائم الحظر
            btnAdblock.setOnClickListener {
                showAdBlockSettingsDialog()
            }

            // 5. زر الإشعارات
            btnNotifications.setOnClickListener {
                loadMobileFacebookPage("https://m.facebook.com/notifications")
            }

            // 6. فتح رسائل فيسبوك بواجهة سطح المكتب
            btnShare.setOnClickListener {
                openDesktopMessages()
            }

            // 7. زر قائمة الاقتراحات والمرشحات
            btnTools.setOnClickListener {
                showFilterMenuDialog()
            }

            // 8. زر الرئيسية
            btnMenu.setOnClickListener {
                configureWebView()
                showToast("تحديث الصفحة الرئيسية")
            }
        } catch (e: Exception) {
            e.printStackTrace()
            showToast("حدث خطأ في تشغيل التطبيق")
        }
    }

    private fun configureWebView() {
        try {
            val settings: WebSettings = webView.settings
            if (defaultUserAgent == null) {
                defaultUserAgent = settings.userAgentString
            }
            settings.userAgentString = defaultUserAgent
            // Facebook يحتاج JavaScript وDOM Storage للجلسة وتسجيل الدخول.
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true

            // لا تسمح لصفحات الويب بقراءة ملفات التطبيق المحلية.
            settings.allowFileAccess = false
            settings.allowFileAccessFromFileURLs = false
            settings.allowUniversalAccessFromFileURLs = false

            // منع تحميل محتوى HTTP غير المشفر داخل صفحات HTTPS.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            }
            // تفعيل Safe Browsing على إصدارات Android التي تدعمه.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                settings.safeBrowsingEnabled = true
            }

            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                cookieManager.setAcceptThirdPartyCookies(webView, true)
            }

            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.databaseEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true

            // يتم إخفاء الصور عبر CSS حتى يمكن إظهارها مجدداً دون إعادة تحميل الصفحة.
            settings.blockNetworkImage = false

            webView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val uri = request?.url ?: return false
                    return routeExternalUrl(uri.toString())
                }

                @Suppress("DEPRECATION")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                    if (url.isNullOrBlank()) return false
                    return routeExternalUrl(url)
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val host = request?.url?.host?.lowercase(Locale.ROOT)
                    if (!host.isNullOrBlank() && (isBlockedHost(host) || isBlockedUrl(request?.url?.toString().orEmpty()))) {
                        return WebResourceResponse(
                            "text/plain",
                            "UTF-8",
                            ByteArrayInputStream(ByteArray(0))
                        )
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                @Suppress("DEPRECATION")
                override fun shouldInterceptRequest(view: WebView?, url: String?): WebResourceResponse? {
                    val host = try { URL(url ?: return null).host.lowercase(Locale.ROOT) } catch (_: Exception) { null }
                    if (!host.isNullOrBlank() && (isBlockedHost(host) || isBlockedUrl(url ?: ""))) {
                        return WebResourceResponse(
                            "text/plain",
                            "UTF-8",
                            ByteArrayInputStream(ByteArray(0))
                        )
                    }
                    return super.shouldInterceptRequest(view, url)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    applyContentFilters()
                    applyMediaVisibility()
                    applyAllCommentsSort()
                    applyEnterNewlineBehavior()
                }
            }

            webView.webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    runOnUiThread {
                        val wantsCamera = request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                        if (!wantsCamera) {
                            request.deny()
                            return@runOnUiThread
                        }
                        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                            request.grant(request.resources.filter {
                                it == PermissionRequest.RESOURCE_VIDEO_CAPTURE
                            }.toTypedArray())
                        } else {
                            pendingWebPermissionRequest = request
                            requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA_PERMISSION_REQUEST_CODE)
                        }
                    }
                }

                override fun onGeolocationPermissionsShowPrompt(
                    origin: String,
                    callback: GeolocationPermissions.Callback
                ) {
                    if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                        callback.invoke(origin, true, false)
                    } else {
                        pendingGeolocationOrigin = origin
                        pendingGeolocationCallback = callback
                        requestPermissions(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            ),
                            LOCATION_PERMISSION_REQUEST_CODE
                        )
                    }
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    this@MainActivity.filePathCallback?.onReceiveValue(null)
                    this@MainActivity.filePathCallback = filePathCallback

                    val intent = fileChooserParams?.createIntent()
                    return try {
                        startActivityForResult(intent!!, FILE_CHOOSER_REQUEST_CODE)
                        true
                    } catch (e: Exception) {
                        this@MainActivity.filePathCallback = null
                        showToast("تعذر فتح مدير الملفات")
                        false
                    }
                }
            }

            loadMobileFacebookPage("https://m.facebook.com")
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * يترك روابط Facebook داخل WebView، ويفتح الروابط الخارجية ومخططات التطبيقات
     * (WhatsApp وTelegram وmailto وtel وغيرها) بواسطة تطبيق Android المناسب.
     */
    private fun routeExternalUrl(rawUrl: String): Boolean {
        val uri = try { Uri.parse(rawUrl) } catch (_: Exception) { return false }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()

        // صفحات Facebook ومسنجر تبقى داخل التطبيق للحفاظ على جلسة تسجيل الدخول.
        val isFacebookHost = host == "facebook.com" || host.endsWith(".facebook.com") ||
            host == "fb.com" || host.endsWith(".fb.com") ||
            host == "messenger.com" || host.endsWith(".messenger.com")
        if ((scheme == "http" || scheme == "https") && isFacebookHost) return false

        // روابط intent:// قد تحتوي على package لتشغيل التطبيق المقصود مباشرة.
        if (scheme == "intent") {
            return try {
                val intent = Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME).apply {
                    action = Intent.ACTION_VIEW
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    component = null
                    selector = null
                }
                try {
                    startActivity(intent)
                } catch (_: Exception) {
                    val fallback = intent.getStringExtra("browser_fallback_url")
                    if (!fallback.isNullOrBlank()) {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallback)))
                    } else {
                        showToast("التطبيق المطلوب غير مثبت")
                    }
                }
                true
            } catch (e: Exception) {
                e.printStackTrace()
                showToast("تعذر فتح الرابط")
                true
            }
        }

        // فتح الروابط الخارجية والتطبيقات عبر Android؛ لا نمنع أو نخفي أي محتوى.
        if (scheme in setOf("http", "https", "whatsapp", "tg", "telegram", "mailto", "tel", "sms", "market")) {
            return try {
                startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
                true
            } catch (_: android.content.ActivityNotFoundException) {
                if (scheme == "http" || scheme == "https") {
                    // لا يوجد متصفح خارجي متاح: دع WebView يحاول فتح صفحة الويب.
                    false
                } else {
                    showToast("لا يوجد تطبيق مثبت لفتح هذا الرابط")
                    true
                }
            } catch (e: Exception) {
                e.printStackTrace()
                showToast("تعذر فتح الرابط")
                true
            }
        }

        // أي مخطط آخر يحاول Android فتحه بالتطبيق المسجل له.
        return if (scheme != "about" && scheme != "javascript" && scheme != "file" && scheme != "data") {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
                true
            } catch (_: Exception) {
                showToast("لا يوجد تطبيق متوافق مع هذا الرابط")
                true
            }
        } else {
            false
        }
    }

    // يعرض صندوق رسائل Facebook باستخدام موقع سطح المكتب داخل WebView.
    private fun openDesktopMessages() {
        try {
            val settings = webView.settings
            if (defaultUserAgent == null) {
                defaultUserAgent = settings.userAgentString
            }
            settings.userAgentString = desktopUserAgent
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            webView.loadUrl("https://www.facebook.com/messages/")
        } catch (e: Exception) {
            e.printStackTrace()
            showToast("تعذر فتح رسائل فيسبوك")
        }
    }

    // يعيد وكيل المستخدم إلى وضع الهاتف عند فتح بقية صفحات فيسبوك.
    private fun loadMobileFacebookPage(url: String) {
        try {
            defaultUserAgent?.let { webView.settings.userAgentString = it }
            webView.loadUrl(url)
        } catch (e: Exception) {
            e.printStackTrace()
            showToast("تعذر فتح الصفحة")
        }
    }

    private fun saveBookmarksToStorage() {
        try {
            val jsonArray = JSONArray()
            for (bookmark in bookmarksList) {
                val jsonObject = JSONObject()
                jsonObject.put("title", bookmark.title)
                jsonObject.put("url", bookmark.url)
                jsonArray.put(jsonObject)
            }
            prefs.edit().putString("SAVED_BOOKMARKS", jsonArray.toString()).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun loadBookmarksFromStorage() {
        bookmarksList.clear()
        try {
            val jsonString = prefs.getString("SAVED_BOOKMARKS", null)
            if (!jsonString.isNullOrEmpty()) {
                val jsonArray = JSONArray(jsonString)
                for (i in 0 until jsonArray.length()) {
                    val jsonObject = jsonArray.getJSONObject(i)
                    val title = jsonObject.optString("title", "")
                    val url = jsonObject.optString("url", "")
                    if (url.isNotEmpty()) {
                        bookmarksList.add(Bookmark(title, url))
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun showBookmarksDialog() {
        if (bookmarksList.isEmpty()) {
            showToast("قائمة المفضلات فارغة")
            return
        }

        val builder = AlertDialog.Builder(this)
        builder.setTitle("المفضلات")

        val listView = ListView(this)
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, bookmarksList)
        listView.adapter = adapter

        val dialog = builder.setView(listView)
            .setNegativeButton("إغلاق", null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            val selectedBookmark = bookmarksList[position]
            loadMobileFacebookPage(selectedBookmark.url)
            dialog.dismiss()
        }

        listView.setOnItemLongClickListener { _, _, position, _ ->
            val selectedBookmark = bookmarksList[position]
            val options = arrayOf("إعادة تسمية", "حذف")

            AlertDialog.Builder(this)
                .setTitle(selectedBookmark.title)
                .setItems(options) { _, which ->
                    when (which) {
                        0 -> showRenameDialog(selectedBookmark, adapter)
                        1 -> {
                            bookmarksList.removeAt(position)
                            saveBookmarksToStorage()
                            adapter.notifyDataSetChanged()
                            showToast("تم حذف المفضلة")
                            if (bookmarksList.isEmpty()) dialog.dismiss()
                        }
                    }
                }
                .show()
            true
        }

        dialog.show()
    }

    private fun showRenameDialog(bookmark: Bookmark, adapter: ArrayAdapter<Bookmark>) {
        val input = EditText(this)
        input.setText(bookmark.title)

        AlertDialog.Builder(this)
            .setTitle("إعادة تسمية المفضلة")
            .setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                val newTitle = input.text.toString().trim()
                if (newTitle.isNotEmpty()) {
                    bookmark.title = newTitle
                    saveBookmarksToStorage()
                    adapter.notifyDataSetChanged()
                    showToast("تم تغيير التسمية")
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun checkAndRequestStoragePermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                arrayOf(
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO
                )
            } else {
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                )
            }

            val listPermissionsNeeded = mutableListOf<String>()
            for (permission in permissions) {
                if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                    listPermissionsNeeded.add(permission)
                }
            }

            if (listPermissionsNeeded.isNotEmpty()) {
                requestPermissions(listPermissionsNeeded.toTypedArray(), PERMISSION_REQUEST_CODE)
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            CAMERA_PERMISSION_REQUEST_CODE -> {
                val request = pendingWebPermissionRequest
                pendingWebPermissionRequest = null
                if (request != null && !request.resources.any { it == PermissionRequest.RESOURCE_VIDEO_CAPTURE || it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }) {
                    request.deny()
                } else if (request != null && grantResults.isNotEmpty() &&
                    grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    request.grant(request.resources.filter {
                        it == PermissionRequest.RESOURCE_VIDEO_CAPTURE
                    }.toTypedArray())
                } else {
                    request?.deny()
                }
            }
            LOCATION_PERMISSION_REQUEST_CODE -> {
                val granted = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                pendingGeolocationCallback?.invoke(pendingGeolocationOrigin, granted, false)
                pendingGeolocationCallback = null
                pendingGeolocationOrigin = null
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FILE_CHOOSER_REQUEST_CODE) {
            if (filePathCallback == null) return
            val result = if (resultCode == RESULT_OK && data != null) {
                WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            } else {
                null
            }
            filePathCallback?.onReceiveValue(result)
            filePathCallback = null
        }
    }

    private fun saveSetting(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    private fun loadSavedSettings() {
        isAdBlockEnabled = prefs.getBoolean("isAdBlockEnabled", false)
        isMediaBlocked = prefs.getBoolean("isMediaBlocked", false)
        hideSponsored = prefs.getBoolean("hideSponsored", false)
        hideSuggestions = prefs.getBoolean("hideSuggestions", false)
        hidePeopleYouMayKnow = prefs.getBoolean("hidePeopleYouMayKnow", false)
        hideReels = prefs.getBoolean("hideReels", false)
        hideStories = prefs.getBoolean("hideStories", false)
        hidePagesYouMayLike = prefs.getBoolean("hidePagesYouMayLike", false)
        hideUnfollowedGroups = prefs.getBoolean("hideUnfollowedGroups", false)
        hideVerifiedPosts = prefs.getBoolean("hideVerifiedPosts", false)
        hideUnfollowedAccounts = prefs.getBoolean("hideUnfollowedAccounts", false)
    }


    private fun loadBlocklistsFromStorage() {
        val enabledAny = blocklists.any { prefs.getBoolean("blocklist_${it.id}_enabled", it.id == "oisd" && prefs.getBoolean("isAdBlockEnabled", false)) }
        isAdBlockEnabled = enabledAny
        rebuildBlockedDomains()
    }

    private fun blocklistFile(list: Blocklist): File = File(filesDir, "blocklist_${list.id}.txt")

    private fun parseBlocklistDomains(content: String): Set<String> {
        val result = HashSet<String>()
        for (rawLine in content.lineSequence()) {
            var line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!") ||
                line.startsWith("[") || line.startsWith("@@")) continue

            if (line.startsWith("||")) {
                line = line.removePrefix("||").substringBefore('^').substringBefore('/')
            } else if (line.startsWith("|http")) {
                line = line.trim('|')
            }

            val tokens = line.split(whitespaceRegex).filter { it.isNotBlank() }
            if (tokens.isEmpty()) continue
            var candidate = if (tokens.size >= 2 &&
                (tokens[0] == "0.0.0.0" || tokens[0] == "127.0.0.1" ||
                 tokens[0] == "::" || tokens[0] == "::1")) tokens[1] else tokens[0]

            candidate = candidate.removePrefix("||").removePrefix("*.")
            if (candidate.startsWith("http://") || candidate.startsWith("https://")) {
                candidate = try { URL(candidate).host } catch (_: Exception) { "" }
            } else {
                candidate = candidate.trim().substringBefore('^').substringBefore('/')
                    .trim('|', '.', ' ')
            }
            candidate = candidate.lowercase(Locale.ROOT).removePrefix("www.")
            if (candidate.length > 2 && candidate.length < 254 &&
                candidate.contains('.') && !candidate.contains(' ') &&
                domainRegex.matches(candidate) &&
                !candidate.startsWith(".") && !candidate.endsWith(".")) {
                result.add(candidate)
            }
        }
        return result
    }

    private fun parseBlocklistUrls(content: String): Set<String> {
        val result = HashSet<String>()
        for (rawLine in content.lineSequence()) {
            val candidate = rawLine.trim().removePrefix("\uFEFF")
            if (!candidate.startsWith("http://") && !candidate.startsWith("https://")) continue
            try {
                val parsed = URL(candidate)
                if (!parsed.host.isNullOrBlank()) result.add(candidate.substringBefore('#'))
            } catch (_: Exception) {
                // تجاهل الأسطر غير الصالحة.
            }
        }
        return result
    }

    // قراءة وتحليل القوائم في الخلفية حتى لا تتوقف واجهة التطبيق عند الفتح أو التصفح.
    private fun rebuildBlockedDomains() {
        blocklistExecutor.execute {
            val merged = HashSet<String>()
            val phishingUrls = HashSet<String>()
            for (list in blocklists) {
                if (!prefs.getBoolean("blocklist_${list.id}_enabled", list.id == "oisd")) continue
                val file = blocklistFile(list)
                if (!file.exists()) continue
                try {
                    val body = file.readText(Charsets.UTF_8)
                    if (list.id == "openphish") {
                        phishingUrls.addAll(parseBlocklistUrls(body))
                    } else {
                        // تحليل الملف كاملاً مرة واحدة بدلاً من إنشاء محلل لكل سطر.
                        merged.addAll(parseBlocklistDomains(body))
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            blockedDomains = merged
            blockedPhishingUrls = phishingUrls
            val enabled = blocklists.any {
                prefs.getBoolean("blocklist_${it.id}_enabled", it.id == "oisd")
            }
            isAdBlockEnabled = enabled
            prefs.edit().putBoolean("isAdBlockEnabled", enabled).apply()
        }
    }

    private fun isTrustedLoginHost(host: String): Boolean {
        val normalized = host.lowercase(Locale.ROOT).trimEnd('.')
        return trustedLoginDomains.any { normalized == it || normalized.endsWith(".$it") }
    }

    private fun isBlockedUrl(value: String): Boolean {
        // HashSet lookup ثابت الزمن تقريباً؛ لا نفحص آلاف روابط التصيد لكل طلب شبكة.
        val normalized = value.substringBefore('#')
        val host = try { URL(normalized).host } catch (_: Exception) { null }
        if (!host.isNullOrBlank() && isTrustedLoginHost(host)) return false
        return blockedPhishingUrls.contains(normalized)
    }

    private fun isBlockedHost(host: String): Boolean {
        val normalized = host.lowercase(Locale.ROOT).trimEnd('.')
        if (isTrustedLoginHost(normalized)) return false
        var candidate = normalized
        while (candidate.contains('.')) {
            if (blockedDomains.contains(candidate)) return true
            candidate = candidate.substringAfter('.')
        }
        return blockedDomains.contains(candidate)
    }

    private fun formatBlocklistDate(timestamp: Long): String {
        if (timestamp <= 0L) return "لم يتم التحديث بعد"
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
    }

    private fun showAdBlockSettingsDialog() {
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.rgb(10, 10, 10))
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            setBackgroundColor(Color.rgb(10, 10, 10))
        }
        scroll.addView(content)

        val title = TextView(this).apply {
            text = "Ad Block Settings"
            textSize = 25f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(22))
        }
        content.addView(title)

        val dialog = AlertDialog.Builder(this)
            .setView(scroll)
            .setNegativeButton("إغلاق", null)
            .create()

        for (list in blocklists) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(14))
                setBackgroundColor(Color.rgb(20, 20, 20))
            }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val name = TextView(this).apply {
                text = list.title
                textSize = 18f
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                gravity = Gravity.CENTER_VERTICAL
            }
            val toggle = Switch(this).apply {
                isChecked = prefs.getBoolean("blocklist_${list.id}_enabled", list.id == "oisd")
                setTextColor(Color.WHITE)
                contentDescription = "تفعيل أو إيقاف ${list.title}"
            }
            header.addView(name)
            header.addView(toggle)
            card.addView(header)

            val count = prefs.getInt("blocklist_${list.id}_count", 0)
            val updated = prefs.getLong("blocklist_${list.id}_updated", 0L)
            val details = TextView(this).apply {
                text = "القواعد: $count • آخر تحديث: ${formatBlocklistDate(updated)}"
                textSize = 14f
                setTextColor(Color.LTGRAY)
                setPadding(0, dp(4), 0, dp(10))
            }
            card.addView(details)

            val updateButton = Button(this).apply {
                text = "تحديث"
                isAllCaps = false
                minHeight = dp(44)
            }
            card.addView(updateButton)

            toggle.setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("blocklist_${list.id}_enabled", checked).apply()
                rebuildBlockedDomains()
                showToast(if (checked) "تم تفعيل ${list.title}" else "تم إيقاف ${list.title}")
            }

            updateButton.setOnClickListener {
                updateButton.isEnabled = false
                updateButton.text = "جارٍ التحديث..."
                details.text = "جارٍ تنزيل وتحديث القواعد..."
                blocklistExecutor.execute {
                    try {
                        val connection = (URL(list.url).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 20000
                            readTimeout = 45000
                            requestMethod = "GET"
                            setRequestProperty("User-Agent", "Rogy-Android/1.0")
                            instanceFollowRedirects = true
                        }
                        val body = try {
                            if (connection.responseCode !in 200..299) {
                                throw IllegalStateException("HTTP ${connection.responseCode}")
                            }
                            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                        } finally {
                            connection.disconnect()
                        }
                        val ruleCount = if (list.id == "openphish") {
                            parseBlocklistUrls(body).size
                        } else {
                            parseBlocklistDomains(body).size
                        }
                        if (ruleCount == 0) throw IllegalStateException("القائمة المستلمة فارغة أو غير صالحة")
                        blocklistFile(list).writeText(body, Charsets.UTF_8)
                        val now = System.currentTimeMillis()
                        prefs.edit()
                            .putInt("blocklist_${list.id}_count", ruleCount)
                            .putLong("blocklist_${list.id}_updated", now)
                            .apply()
                        runOnUiThread {
                            rebuildBlockedDomains()
                            details.text = "القواعد: ${ruleCount} • آخر تحديث: ${formatBlocklistDate(now)}"
                            updateButton.isEnabled = true
                            updateButton.text = "تحديث"
                            showToast("تم تحديث ${list.title}")
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            val oldCount = prefs.getInt("blocklist_${list.id}_count", 0)
                            val oldUpdated = prefs.getLong("blocklist_${list.id}_updated", 0L)
                            details.text = "القواعد: $oldCount • آخر تحديث: ${formatBlocklistDate(oldUpdated)}"
                            updateButton.isEnabled = true
                            updateButton.text = "إعادة المحاولة"
                            showToast("فشل تحديث ${list.title}: تحقق من الاتصال")
                        }
                    }
                }
            }

            val cardParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
            content.addView(card, cardParams)
        }

        val updateAll = Button(this).apply {
            text = "تحديث جميع القوائم"
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener {
                for (index in 0 until content.childCount) {
                    val card = content.getChildAt(index) as? LinearLayout ?: continue
                    if (card.childCount < 3) continue
                    val button = card.getChildAt(2) as? Button ?: continue
                    button.performClick()
                }
            }
        }
        content.addView(updateAll)
        dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.black)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // عرض القائمة كاملة بجميع الخيارات الـ 9
    private fun showFilterMenuDialog() {
        val options = arrayOf(
            "إخفاء الممول" + if (hideSponsored) " [مفعل]" else "",
            "إخفاء اقتراحات قد تعجبك" + if (hideSuggestions) " [مفعل]" else "",
            "إخفاء أشخاص قد تعرفهم" + if (hidePeopleYouMayKnow) " [مفعل]" else "",
            "إخفاء الريلز" + if (hideReels) " [مفعل]" else "",
            "إخفاء القصص" + if (hideStories) " [مفعل]" else "",
            "إخفاء صفحات قد تعجبك" + if (hidePagesYouMayLike) " [مفعل]" else "",
            "إخفاء منشورات المجموعات غير المتابعة" + if (hideUnfollowedGroups) " [مفعل]" else "",
            "إخفاء المنشورات ذات علامة الصح الزرقاء" + if (hideVerifiedPosts) " [مفعل]" else "",
            "إخفاء منشورات حسابات لم أتابعها" + if (hideUnfollowedAccounts) " [مفعل]" else "",
        )

        AlertDialog.Builder(this)
            .setTitle("مرشحات المحتوى")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> { hideSponsored = !hideSponsored; saveSetting("hideSponsored", hideSponsored) }
                    1 -> { hideSuggestions = !hideSuggestions; saveSetting("hideSuggestions", hideSuggestions) }
                    2 -> { hidePeopleYouMayKnow = !hidePeopleYouMayKnow; saveSetting("hidePeopleYouMayKnow", hidePeopleYouMayKnow) }
                    3 -> { hideReels = !hideReels; saveSetting("hideReels", hideReels) }
                    4 -> { hideStories = !hideStories; saveSetting("hideStories", hideStories) }
                    5 -> { hidePagesYouMayLike = !hidePagesYouMayLike; saveSetting("hidePagesYouMayLike", hidePagesYouMayLike) }
                    6 -> { hideUnfollowedGroups = !hideUnfollowedGroups; saveSetting("hideUnfollowedGroups", hideUnfollowedGroups) }
                    7 -> { hideVerifiedPosts = !hideVerifiedPosts; saveSetting("hideVerifiedPosts", hideVerifiedPosts) }
                    8 -> { hideUnfollowedAccounts = !hideUnfollowedAccounts; saveSetting("hideUnfollowedAccounts", hideUnfollowedAccounts) }
                }
                applyContentFilters()
                showToast("تم تحديث الفلتر")
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    // يطبق الإخفاء على الصور الموجودة حالياً وأي صور تضاف لاحقاً عبر DOM،
    // من دون إعادة تحميل الصفحة أو تعطيل تنزيل الصور من الشبكة.
    private fun applyMediaVisibility() {
        val jsScript = if (isMediaBlocked) {
            "(function() {" +
                "var id = 'fbs10-media-visibility-style';" +
                "var style = document.getElementById(id);" +
                "if (!style) {" +
                    "style = document.createElement('style');" +
                    "style.id = id;" +
                    "style.textContent = 'img, picture, video[poster], svg image, [role=img] { display: none !important; }';" +
                    "(document.head || document.documentElement).appendChild(style);" +
                "}" +
            "})();"
        } else {
            "(function() {" +
                "var style = document.getElementById('fbs10-media-visibility-style');" +
                "if (style) style.remove();" +
            "})();"
        }
        if (::webView.isInitialized) {
            webView.evaluateJavascript(jsScript, null)
        }
    }

    // يختار "كل التعليقات" تلقائياً بدلاً من "الأكثر ملاءمة" عند فتح التعليقات.
    // يعمل على تسميات فيسبوك العربية والإنجليزية، ولا يغيّر أي إعدادات أخرى.
    private fun applyAllCommentsSort() {
        val script = """
            (function() {
                if (window.__rogyAllCommentsSortInstalled) return;
                window.__rogyAllCommentsSortInstalled = true;

                var relevantLabels = ['الأكثر ملاءمة', 'Most relevant', 'Most Relevant'];
                var allLabels = ['كل التعليقات', 'All comments', 'All Comments'];

                function labelOf(el) {
                    return ((el && (el.innerText || el.textContent)) || '')
                        .replace(/\\s+/g, ' ').trim();
                }

                function findVisible(elements, labels) {
                    for (var i = 0; i < elements.length; i++) {
                        var el = elements[i];
                        if (!el || !el.getBoundingClientRect ||
                            el.getBoundingClientRect().width === 0 ||
                            el.getBoundingClientRect().height === 0) continue;
                        var text = labelOf(el);
                        for (var j = 0; j < labels.length; j++) {
                            if (text === labels[j] || text.indexOf(labels[j]) !== -1) return el;
                        }
                    }
                    return null;
                }

                function selectAllComments() {
                    var controls = document.querySelectorAll(
                        '[role="button"], button, [role="menuitem"], a'
                    );
                    var trigger = findVisible(controls, relevantLabels);
                    if (!trigger) return;

                    if (trigger.getAttribute('data-rogy-all-comments-opened') === '1') return;
                    trigger.setAttribute('data-rogy-all-comments-opened', '1');
                    trigger.click();

                    window.setTimeout(function() {
                        var menuItems = document.querySelectorAll(
                            '[role="menuitem"], [role="option"], [role="button"], button, a, span, div'
                        );
                        var option = findVisible(menuItems, allLabels);
                        if (option) {
                            var clickable = option.closest(
                                '[role="menuitem"], [role="option"], [role="button"], button, a'
                            ) || option;
                            clickable.click();
                        } else {
                            trigger.removeAttribute('data-rogy-all-comments-opened');
                        }
                    }, 300);
                }

                selectAllComments();
                var observer = new MutationObserver(function() {
                    selectAllComments();
                });
                observer.observe(document.documentElement, {
                    childList: true,
                    subtree: true,
                    attributes: false
                });
                window.setTimeout(selectAllComments, 700);
                window.setTimeout(selectAllComments, 1600);
            })();
        """.trimIndent()
        if (::webView.isInitialized) {
            webView.evaluateJavascript(script, null)
        }
    }


    // يجعل زر Enter داخل محرر رسائل فيسبوك يضيف سطراً جديداً بدلاً من إرسال الرسالة.
    // يعمل داخل محادثات Messenger فقط، ولا يغيّر سلوك حقول البحث أو بقية النماذج.
    private fun applyEnterNewlineBehavior() {
        val script = """
            (function() {
                if (window.__rogyEnterNewlineInstalled) return;
                window.__rogyEnterNewlineInstalled = true;

                function isMessengerPage() {
                    return /\/(messages|messenger)(\/|$)/i.test(location.pathname) ||
                           /messenger\.com/i.test(location.hostname);
                }

                function insertNewLine(el) {
                    try {
                        if (el.isContentEditable || el.getAttribute('contenteditable') === 'true') {
                            el.focus();
                            if (!document.execCommand('insertLineBreak', false, null)) {
                                var selection = window.getSelection();
                                if (selection && selection.rangeCount) {
                                    var range = selection.getRangeAt(0);
                                    range.deleteContents();
                                    var br = document.createElement('br');
                                    range.insertNode(br);
                                    range.setStartAfter(br);
                                    range.collapse(true);
                                    selection.removeAllRanges();
                                    selection.addRange(range);
                                }
                            }
                            el.dispatchEvent(new Event('input', {bubbles: true}));
                            return true;
                        }

                        if (el.tagName === 'TEXTAREA') {
                            var start = el.selectionStart;
                            var end = el.selectionEnd;
                            el.setRangeText('\\n', start, end, 'end');
                            el.dispatchEvent(new Event('input', {bubbles:true}));
                            return true;
                        }
                    } catch (e) {}
                    return false;
                }

                document.addEventListener('keydown', function(event) {
                    if (event.key !== 'Enter' && event.keyCode !== 13) return;
                    if (!isMessengerPage()) return;

                    var target = event.target;
                    if (!target || !target.closest) return;

                    var editor = target.closest(
                        '[contenteditable="true"][role="textbox"], ' +
                        '[contenteditable="true"][data-lexical-editor="true"], ' +
                        '[contenteditable="true"], textarea'
                    );
                    if (!editor) return;

                    // لا نعترض Enter في حقول البحث أو النماذج خارج محرر الرسائل.
                    var label = [
                        editor.getAttribute('aria-label') || '',
                        editor.getAttribute('data-testid') || '',
                        editor.getAttribute('placeholder') || '',
                        editor.getAttribute('data-placeholder') || ''
                    ].join(' ').toLowerCase();

                    var isComposer = /message|رسالة|reply|رد|chat|محادث/.test(label) ||
                        !!editor.closest('[data-testid*="composer"], [data-testid*="message"], ' +
                                         '[aria-label*="message" i], [aria-label*="رسالة"]');

                    // في واجهة Messenger قد لا يضع فيسبوك وصفاً للمحرر؛
                    // وجود محرر contenteditable داخل صفحة المحادثات يكفي.
                    if (!isComposer && !(editor.isContentEditable && /\/(messages|messenger)(\/|$)/i.test(location.pathname))) return;

                    event.preventDefault();
                    event.stopPropagation();
                    if (event.stopImmediatePropagation) event.stopImmediatePropagation();
                    insertNewLine(editor);
                }, true);
            })();
        """.trimIndent()
        if (::webView.isInitialized) {
            webView.evaluateJavascript(script, null)
        }
    }

    private fun applyAdBlockScript() {
        webView.loadUrl("javascript:(function() { " +
                "var elements = document.querySelectorAll('iframe, .ad, .ads, .banner');" +
                "for(var i=0; i<elements.length; i++) { elements[i].remove(); }" +
                "})()")
    }

    private fun applyContentFilters() {
        if (!::webView.isInitialized) return

        val config = JSONObject()
            .put("sponsored", hideSponsored)
            .put("suggestions", hideSuggestions)
            .put("people", hidePeopleYouMayKnow)
            .put("reels", hideReels)
            .put("stories", hideStories)
            .put("pages", hidePagesYouMayLike)
            .put("groups", hideUnfollowedGroups)
            .put("verified", hideVerifiedPosts)
            .put("unfollowed", hideUnfollowedAccounts)

        val script = """
            (function() {
                var cfg = __ROGY_FILTER_CONFIG__;
                window.__rogyFilterConfig = cfg;

                if (!window.__rogyFilterStyle) {
                    var style = document.createElement('style');
                    style.id = 'rogy-content-filter-style';
                    style.textContent = '[data-rogy-filter-hidden="1"]{display:none!important;visibility:hidden!important;height:0!important;min-height:0!important;overflow:hidden!important;margin:0!important;padding:0!important;border:0!important}';
                    (document.head || document.documentElement).appendChild(style);
                    window.__rogyFilterStyle = true;
                }

                function textOf(el) {
                    return ((el && (el.innerText || el.textContent)) || '')
                        .replace(/\s+/g, ' ').trim().toLowerCase();
                }

                function hasAny(text, terms) {
                    for (var i = 0; i < terms.length; i++) {
                        if (text.indexOf(terms[i]) !== -1) return true;
                    }
                    return false;
                }

                function cardFor(el) {
                    if (!el) return null;
                    var card = el.closest('div[role="article"], article, [data-pagelet^="FeedUnit_"], [data-testid="story"], [data-testid*="post"]');
                    if (card) return card;
                    var node = el;
                    for (var i = 0; i < 7 && node && node.parentElement; i++) {
                        node = node.parentElement;
                        if (node.matches && node.matches('div[role="main"], main, body')) break;
                        var rect = node.getBoundingClientRect ? node.getBoundingClientRect() : null;
                        if (rect && rect.width > 240 && rect.height > 90) {
                            var t = textOf(node);
                            if (t.length > 25 && t.length < 7000) return node;
                        }
                    }
                    return null;
                }

                function hideCard(el) {
                    var card = cardFor(el);
                    if (card && card !== document.body && card !== document.documentElement) {
                        card.setAttribute('data-rogy-filter-hidden', '1');
                    }
                }

                function clearOldMarks() {
                    var marked = document.querySelectorAll('[data-rogy-filter-hidden="1"]');
                    for (var i = 0; i < marked.length; i++) {
                        marked[i].removeAttribute('data-rogy-filter-hidden');
                    }
                }

                function scan() {
                    if (!document.body) return;
                    clearOldMarks();

                    var articles = document.querySelectorAll('div[role="article"], article, [data-pagelet^="FeedUnit_"], [data-testid*="post"]');
                    var all = document.querySelectorAll('div, span, a, h2, h3, [role="heading"], [aria-label]');
                    var sponsored = ['sponsored', 'ممول', 'إعلان ممول', 'برعاية'];
                    var suggestion = ['suggested for you', 'مقترح لك', 'اقتراحات قد تعجبك', 'قد يعجبك'];
                    var people = ['people you may know', 'أشخاص قد تعرفهم', 'أشخاص قد تعرفهم على facebook'];
                    var reels = ['reels', 'ريلز', 'مقاطع ريلز'];
                    var stories = ['stories', 'القصص', 'قصتك'];
                    var pages = ['pages you may like', 'صفحات قد تعجبك', 'صفحات مقترحة'];
                    var groups = ['join group', 'انضمام إلى المجموعة', 'انضم إلى المجموعة', 'مجموعة مقترحة'];
                    var follow = ['follow', 'متابعة'];
                    var join = ['join', 'انضمام'];

                    for (var i = 0; i < articles.length; i++) {
                        var article = articles[i];
                        var t = textOf(article);
                        if (cfg.sponsored && hasAny(t, sponsored)) article.setAttribute('data-rogy-filter-hidden', '1');
                        if (cfg.suggestions && hasAny(t, suggestion)) article.setAttribute('data-rogy-filter-hidden', '1');
                        if (cfg.people && hasAny(t, people)) article.setAttribute('data-rogy-filter-hidden', '1');
                        if (cfg.reels && (hasAny(t, reels) || article.querySelector('a[href*="/reel/"], a[href*="/reels/"]'))) article.setAttribute('data-rogy-filter-hidden', '1');
                        if (cfg.stories && (hasAny(t, stories) || article.querySelector('a[href*="/stories/"]'))) article.setAttribute('data-rogy-filter-hidden', '1');
                        if (cfg.pages && hasAny(t, pages)) article.setAttribute('data-rogy-filter-hidden', '1');

                        if (cfg.verified) {
                            var badges = article.querySelectorAll('[aria-label], [title], [data-testid]');
                            for (var b = 0; b < badges.length; b++) {
                                var badgeText = ((badges[b].getAttribute('aria-label') || '') + ' ' +
                                    (badges[b].getAttribute('title') || '') + ' ' +
                                    (badges[b].getAttribute('data-testid') || '')).toLowerCase();
                                if (hasAny(badgeText, ['verified', 'موثق', 'تم التحقق'])) {
                                    article.setAttribute('data-rogy-filter-hidden', '1');
                                    break;
                                }
                            }
                        }

                        if (cfg.unfollowed) {
                            var buttons = article.querySelectorAll('a, button, [role="button"]');
                            for (var q = 0; q < buttons.length; q++) {
                                var bt = textOf(buttons[q]);
                                if (bt === 'follow' || bt === 'متابعة') {
                                    article.setAttribute('data-rogy-filter-hidden', '1');
                                    break;
                                }
                            }
                        }

                        if (cfg.groups && hasAny(t, groups)) {
                            article.setAttribute('data-rogy-filter-hidden', '1');
                        }
                    }

                    // إخفاء وحدات الاقتراحات والقصص والريلز التي لا تظهر كمنشورات منفردة.
                    for (var j = 0; j < all.length; j++) {
                        var el = all[j];
                        if (!el || el.children.length > 3) continue;
                        var label = textOf(el);
                        if (!label || label.length > 180) continue;

                        if (cfg.people && hasAny(label, people)) hideCard(el);
                        if (cfg.suggestions && hasAny(label, suggestion)) hideCard(el);
                        if (cfg.pages && hasAny(label, pages)) hideCard(el);
                        if (cfg.stories && (label === 'stories' || label === 'القصص')) hideCard(el);
                        if (cfg.reels && (label === 'reels' || label === 'ريلز')) hideCard(el);
                    }

                    // إخفاء المنشورات أو التعليقات التي تحتوي روابط خارجية أو إحالات إلى واتساب/تليجرام.
                    // إخفاء منشورات المجموعات التي يظهر عليها إجراء الانضمام.
                    if (cfg.groups) {
                        var actions = document.querySelectorAll('a, button, [role="button"]');
                        for (var k = 0; k < actions.length; k++) {
                            var actionText = textOf(actions[k]);
                            if (actionText === 'join group' || actionText === 'انضمام إلى المجموعة' || actionText === 'انضم إلى المجموعة') {
                                hideCard(actions[k]);
                            }
                        }
                    }
                }

                if (window.__rogyFilterObserver) {
                    window.__rogyFilterObserver.disconnect();
                }
                scan();
                var timer = null;
                window.__rogyFilterObserver = new MutationObserver(function() {
                    if (timer) return;
                    timer = window.setTimeout(function() {
                        timer = null;
                        scan();
                    }, 350);
                });
                window.__rogyFilterObserver.observe(document.documentElement, {
                    childList: true,
                    subtree: true,
                    characterData: true
                });
            })();
        """.trimIndent().replace("__ROGY_FILTER_CONFIG__", config.toString())

        webView.evaluateJavascript(script, null)
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
