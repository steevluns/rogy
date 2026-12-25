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
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ListView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

data class Bookmark(var title: String, val url: String) {
    override fun toString(): String = title
}

class MainActivity : Activity() {

    private lateinit var webView: WebView
    private lateinit var prefs: SharedPreferences
    private val bookmarksList = mutableListOf<Bookmark>()

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private val FILE_CHOOSER_REQUEST_CODE = 1001
    private val PERMISSION_REQUEST_CODE = 2002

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

            // 4. زر إخفاء الإعلانات
            btnAdblock.setOnClickListener {
                isAdBlockEnabled = !isAdBlockEnabled
                saveSetting("isAdBlockEnabled", isAdBlockEnabled)
                if (isAdBlockEnabled) {
                    applyAdBlockScript()
                    showToast("تم تفعيل مانع الإعلانات")
                } else {
                    showToast("تم إيقاف مانع الإعلانات")
                }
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
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = true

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
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (isAdBlockEnabled) applyAdBlockScript()
                    applyContentFilters()
                    applyMediaVisibility()
                    try {
                        CookieManager.getInstance().flush()
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }

            webView.webChromeClient = object : WebChromeClient() {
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
            "إخفاء منشورات حسابات لم أتابعها" + if (hideUnfollowedAccounts) " [مفعل]" else ""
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

    private fun applyAdBlockScript() {
        webView.loadUrl("javascript:(function() { " +
                "var elements = document.querySelectorAll('iframe, .ad, .ads, .banner');" +
                "for(var i=0; i<elements.length; i++) { elements[i].remove(); }" +
                "})()")
    }

    private fun applyContentFilters() {
        val jsScript = "javascript:(function() { " +
                "if($hideSponsored) { /* كود إخفاء الممول */ }" +
                "if($hideReels) { /* كود إخفاء الريلز */ }" +
                "if($hideStories) { /* كود إخفاء القصص */ }" +
                "})()"
        webView.loadUrl(jsScript)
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