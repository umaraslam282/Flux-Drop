package com.example.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.data.model.CookieStatus
import com.example.data.preferences.CookieSiteShortcut
import com.example.data.preferences.CookieSiteShortcuts
import com.example.ui.theme.MonoFontFamily

private enum class CookieTab {
    BROWSER,
    IMPORT
}

/**
 * Builds a clean User-Agent matching the device's REAL Chromium WebView engine version so
 * modern React/Polaris sites (Instagram, YouTube, X) never mismatch Sec-CH-UA headers or
 * break hydration on a black splash screen.
 */
internal fun buildMatchingUserAgent(context: Context, desktopMode: Boolean): String {
    val defaultUa = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
    val chromeVersion = Regex("""Chrome/([\d.]+)""").find(defaultUa)?.groupValues?.get(1) ?: "134.0.0.0"
    return if (desktopMode) {
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVersion Safari/537.36"
    } else if (defaultUa.isNotBlank()) {
        defaultUa
            .replace("; wv)", ")")
            .replace(Regex("""\sVersion/[\d.]+"""), "")
    } else {
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVersion Mobile Safari/537.36"
    }
}

/**
 * Extracts a safe HTTP/HTTPS fallback URL from an Android intent:// deep link if present.
 */
internal fun extractIntentFallbackUrl(rawUrl: String): String? {
    val match = Regex("""S\.browser_fallback_url=([^;]+)""").find(rawUrl) ?: return null
    val decoded = runCatching { Uri.decode(match.groupValues[1]) }.getOrNull() ?: return null
    return decoded.takeIf { it.startsWith("https://") || it.startsWith("http://") }
}

/**
 * Full-screen, edge-to-edge, IME-aware One-Time Sign-In & Cookie Manager for Horizon Download Manager.
 *
 * Instagram Fix:
 * - Instagram's mobile web often displays the splash logo and then renders a solid black screen
 *   inside Android WebView due to Polaris mobile hydration/app-redirect issues.
 * - Uses the device's real Chromium version UA, defaults Instagram to Desktop Chrome login mode,
 *   sets explicit MATCH_PARENT layout params & white surface backing, blocks native-app deep links
 *   (`instagram://`, `intent://`), routes OAuth popups into the same WebView, and includes a 1-tap
 *   Desktop/Mobile mode toggle + blank-page recovery watchdog.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CookieManagerDialog(
    cookieStatus: CookieStatus,
    initialPlatformHint: String?,
    onDismiss: () -> Unit,
    onImportUri: (Uri) -> Unit,
    onSavePastedText: (String) -> Unit,
    onSyncWebView: (List<String>, String) -> Unit,
    onClearCookies: () -> Unit
) {
    var activeTab by remember { mutableStateOf(CookieTab.BROWSER) }
    val initialSite = remember(initialPlatformHint) {
        CookieSiteShortcuts.all.firstOrNull { site ->
            initialPlatformHint != null &&
                site.name.contains(initialPlatformHint.substringBefore(' '), ignoreCase = true)
        } ?: CookieSiteShortcuts.all.first()
    }
    var selectedSite by remember { mutableStateOf<CookieSiteShortcut>(initialSite) }
    var desktopMode by remember(selectedSite.name) { mutableStateOf(selectedSite.preferDesktopMode) }
    var currentLoadedUrl by remember { mutableStateOf(initialSite.loginUrl) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isPageLoading by remember { mutableStateOf(true) }
    var canGoBack by remember { mutableStateOf(false) }
    var siteMenuExpanded by remember { mutableStateOf(false) }
    var showHelpDialog by remember { mutableStateOf(false) }
    var showBlankRecoveryBanner by remember(selectedSite.name) { mutableStateOf(false) }
    var autoFlippedModeOnce by remember(selectedSite.name) { mutableStateOf(false) }
    var pastedCookies by remember { mutableStateOf("") }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    // Track whether the user already had an active WebView login before opening this site
    var initiallyHadAuth by remember(selectedSite.name) {
        mutableStateOf(CookieSiteShortcuts.hasActiveWebViewAuth(selectedSite))
    }
    var authDetectedNow by remember(selectedSite.name) {
        mutableStateOf(initiallyHadAuth)
    }
    var autoSyncedOnce by remember(selectedSite.name) { mutableStateOf(false) }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    fun dismissCleanly() {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        onDismiss()
    }

    fun triggerSync(site: CookieSiteShortcut, loadedUrl: String) {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        val urlsToHarvest = (site.cookieDomains + loadedUrl).distinct()
        onSyncWebView(urlsToHarvest, site.name)
    }

    // Hardware back button navigates back in WebView before closing the sign-in screen
    BackHandler {
        val wv = webViewRef
        if (activeTab == CookieTab.BROWSER && wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            dismissCleanly()
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri ->
            if (uri != null) {
                onImportUri(uri)
            }
        }
    )

    val webViewKey = "${selectedSite.loginUrl}|desktop=$desktopMode"

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag("cookie_manager_fullscreen")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Compact top bar (~54dp) so WebView gets maximum vertical space
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = ::dismissCleanly,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("cookie_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close Sign In"
                    )
                }

                // Platform dropdown selector pill
                Box(modifier = Modifier.weight(1f)) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { siteMenuExpanded = true }
                            .testTag("cookie_site_selector")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Language,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "${selectedSite.name} Sign In",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "Switch Platform",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = siteMenuExpanded,
                        onDismissRequest = { siteMenuExpanded = false }
                    ) {
                        CookieSiteShortcuts.all.forEach { site ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = site.name,
                                        fontWeight = if (site.name == selectedSite.name) {
                                            FontWeight.Bold
                                        } else {
                                            FontWeight.Normal
                                        }
                                    )
                                },
                                onClick = {
                                    siteMenuExpanded = false
                                    activeTab = CookieTab.BROWSER
                                    selectedSite = site
                                    desktopMode = site.preferDesktopMode
                                    currentLoadedUrl = site.loginUrl
                                    showBlankRecoveryBanner = false
                                }
                            )
                        }
                    }
                }

                // Desktop / Mobile browser mode toggle (fixes sites that show broken mobile splashes)
                if (activeTab == CookieTab.BROWSER) {
                    IconButton(
                        onClick = {
                            desktopMode = !desktopMode
                            showBlankRecoveryBanner = false
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("cookie_toggle_desktop_mode")
                    ) {
                        Icon(
                            imageVector = if (desktopMode) Icons.Rounded.Computer else Icons.Rounded.PhoneAndroid,
                            contentDescription = if (desktopMode) "Desktop View (Tap for Mobile)" else "Mobile View (Tap for Desktop)",
                            tint = if (desktopMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Toggle between Browser Sign-In and Import/Paste cookies.txt
                Surface(
                    shape = CircleShape,
                    color = if (activeTab == CookieTab.IMPORT) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            activeTab = if (activeTab == CookieTab.BROWSER) {
                                CookieTab.IMPORT
                            } else {
                                CookieTab.BROWSER
                            }
                        }
                        .testTag("cookie_toggle_import_tab")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (activeTab == CookieTab.BROWSER) {
                                Icons.Rounded.FileOpen
                            } else {
                                Icons.Rounded.Language
                            },
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = if (activeTab == CookieTab.IMPORT) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        Text(
                            text = if (activeTab == CookieTab.BROWSER) "Import" else "Browser",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (activeTab == CookieTab.IMPORT) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }

                // Help / Why sign in?
                IconButton(
                    onClick = { showHelpDialog = true },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("cookie_help_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.HelpOutline,
                        contentDescription = stringResource(R.string.cookie_sandbox_title),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (isPageLoading && activeTab == CookieTab.BROWSER) {
                LinearProgressIndicator(
                    progress = { (loadProgress / 100f).coerceIn(0.08f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                )
            } else {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            // Main content area
            if (activeTab == CookieTab.BROWSER) {
                // Auto-detected login confirmation banner
                AnimatedVisibility(visible = authDetectedNow) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "${selectedSite.name} login detected! Tap Save Login to finish.",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // Blank/black page recovery banner (if any site's SPA fails to hydrate)
                AnimatedVisibility(visible = showBlankRecoveryBanner && !authDetectedNow) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Page looks blank? Switch browser view or reload.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    desktopMode = !desktopMode
                                    showBlankRecoveryBanner = false
                                }
                            ) {
                                Text(if (desktopMode) "Mobile View" else "Desktop View")
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                // Prevent black transparent surface bleed during SPA hydration
                                setBackgroundColor(AndroidColor.WHITE)
                                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                                isFocusable = true
                                isFocusableInTouchMode = true

                                val cm = CookieManager.getInstance()
                                cm.setAcceptCookie(true)
                                cm.setAcceptThirdPartyCookies(this, true)

                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    cacheMode = WebSettings.LOAD_DEFAULT
                                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    mediaPlaybackRequiresUserGesture = false
                                    setSupportZoom(true)
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                    javaScriptCanOpenWindowsAutomatically = true
                                    setSupportMultipleWindows(true)
                                    userAgentString = buildMatchingUserAgent(ctx, desktopMode)
                                }

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
                                        isPageLoading = newProgress < 100
                                    }

                                    // Route popup windows (e.g. Meta/Facebook/Google OAuth) into same WebView
                                    override fun onCreateWindow(
                                        view: WebView?,
                                        isDialog: Boolean,
                                        isUserGesture: Boolean,
                                        resultMsg: Message?
                                    ): Boolean {
                                        val targetUrl = view?.hitTestResult?.extra
                                        if (!targetUrl.isNullOrBlank() && targetUrl.startsWith("http")) {
                                            view.loadUrl(targetUrl)
                                            return false
                                        }
                                        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                        val popupBridge = WebView(ctx).apply {
                                            webViewClient = object : WebViewClient() {
                                                override fun shouldOverrideUrlLoading(
                                                    v: WebView?,
                                                    req: WebResourceRequest?
                                                ): Boolean {
                                                    val url = req?.url?.toString()
                                                    if (!url.isNullOrBlank() && (url.startsWith("https://") || url.startsWith("http://"))) {
                                                        view?.loadUrl(url)
                                                    }
                                                    v?.destroy()
                                                    return true
                                                }
                                            }
                                        }
                                        transport.webView = popupBridge
                                        resultMsg.sendToTarget()
                                        return true
                                    }
                                }

                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val rawUrl = request?.url?.toString().orEmpty()
                                        val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                        // Allow normal web and inline SPA navigation schemes
                                        if (scheme in setOf("http", "https", "about", "data", "blob", "javascript")) {
                                            return false
                                        }
                                        // If Instagram/Meta tries to hijack via intent://, load fallback URL in WebView
                                        if (scheme == "intent") {
                                            val fallback = extractIntentFallbackUrl(rawUrl)
                                            if (!fallback.isNullOrBlank()) {
                                                view?.loadUrl(fallback)
                                            }
                                        }
                                        // Block native app deep links (instagram://, fb://, market://, etc.)
                                        return true
                                    }

                                    override fun onPageStarted(
                                        view: WebView?,
                                        url: String?,
                                        favicon: android.graphics.Bitmap?
                                    ) {
                                        isPageLoading = true
                                        canGoBack = view?.canGoBack() == true
                                        if (!url.isNullOrBlank()) currentLoadedUrl = url
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        isPageLoading = false
                                        canGoBack = view?.canGoBack() == true
                                        val finalUrl = url ?: currentLoadedUrl
                                        if (finalUrl.isNotBlank()) currentLoadedUrl = finalUrl
                                        CookieManager.getInstance().flush()

                                        val activeSite = selectedSite
                                        val nowLoggedIn = CookieSiteShortcuts.hasActiveWebViewAuth(activeSite)
                                        authDetectedNow = nowLoggedIn

                                        // If Google login finished on myaccount/google.com without redirecting to YouTube,
                                        // load m.youtube.com once so YouTube mints its own SAPISID / LOGIN_INFO cookies.
                                        if (activeSite.name == "YouTube" &&
                                            !nowLoggedIn &&
                                            CookieSiteShortcuts.hasGoogleAccountAuth() &&
                                            !finalUrl.contains("youtube.com", ignoreCase = true) &&
                                            !finalUrl.contains("accounts.google.com", ignoreCase = true)
                                        ) {
                                            view?.loadUrl("https://m.youtube.com/")
                                            return
                                        }

                                        // Instagram blank-mount watchdog: after 2.2s verify DOM actually rendered inputs/content
                                        if (activeSite.name == "Instagram" && !nowLoggedIn && view != null) {
                                            view.postDelayed({
                                                runCatching {
                                                    view.evaluateJavascript(
                                                        "(function(){var i=document.querySelectorAll('input').length;var t=(document.body&&document.body.innerText||'').trim().length;return i+':'+t;})();"
                                                    ) { result ->
                                                        val cleaned = result?.trim('"').orEmpty()
                                                        val parts = cleaned.split(':')
                                                        val inputs = parts.getOrNull(0)?.toIntOrNull() ?: 1
                                                        val textLen = parts.getOrNull(1)?.toIntOrNull() ?: 100
                                                        if (inputs == 0 && textLen < 25) {
                                                            if (!autoFlippedModeOnce) {
                                                                autoFlippedModeOnce = true
                                                                desktopMode = !desktopMode
                                                            } else {
                                                                showBlankRecoveryBanner = true
                                                            }
                                                        } else {
                                                            showBlankRecoveryBanner = false
                                                        }
                                                    }
                                                }
                                            }, 2200L)
                                        }

                                        // Auto-save on fresh one-time login once redirected back to platform
                                        val isOnLoginGate = finalUrl.contains("accounts.google.com", ignoreCase = true) ||
                                            finalUrl.contains("/login", ignoreCase = true) ||
                                            finalUrl.contains("/signin", ignoreCase = true)
                                        if (nowLoggedIn && !initiallyHadAuth && !autoSyncedOnce && !isOnLoginGate) {
                                            autoSyncedOnce = true
                                            triggerSync(activeSite, finalUrl)
                                        }
                                    }
                                }
                                tag = webViewKey
                                loadUrl(selectedSite.loginUrl)
                                webViewRef = this
                            }
                        },
                        update = { webView ->
                            webViewRef = webView
                            if (webView.tag != webViewKey) {
                                webView.clearFocus()
                                webView.tag = webViewKey
                                webView.settings.userAgentString = buildMatchingUserAgent(webView.context, desktopMode)
                                webView.loadUrl(selectedSite.loginUrl)
                            }
                        },
                        onRelease = { webView ->
                            if (webViewRef === webView) webViewRef = null
                            webView.clearFocus()
                            webView.stopLoading()
                            webView.onPause()
                            webView.destroy()
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Slim browser control + Save Login action bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = { webViewRef?.goBack() },
                        enabled = canGoBack,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Page Back"
                        )
                    }

                    IconButton(
                        onClick = {
                            showBlankRecoveryBanner = false
                            webViewRef?.reload()
                        },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Reload Page"
                        )
                    }

                    if (cookieStatus.hasCookies) {
                        IconButton(
                            onClick = onClearCookies,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Clear Saved Cookies",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    Button(
                        onClick = { triggerSync(selectedSite, currentLoadedUrl) },
                        shape = MaterialTheme.shapes.small,
                        colors = if (authDetectedNow) {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.tertiary,
                                contentColor = MaterialTheme.colorScheme.onTertiary
                            )
                        } else {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("sync_webview_cookies_button")
                    ) {
                        Icon(
                            imageVector = if (authDetectedNow) Icons.Rounded.CheckCircle else Icons.Rounded.Sync,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (authDetectedNow) "Save ${selectedSite.name} Login" else "Done • Save Login",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                // Import cookies.txt via SAF or Paste text
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (cookieStatus.hasCookies) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Active cookies.txt (${cookieStatus.entryCount} entries)",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                    Text(
                                        text = cookieStatus.domains.take(6).joinToString(", "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(onClick = onClearCookies) {
                                    Text("Clear", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            filePickerLauncher.launch(arrayOf("text/plain", "text/*", "*/*"))
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("import_cookies_file_button")
                    ) {
                        Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Import cookies.txt File")
                    }

                    Text(
                        text = "Or paste Netscape cookies.txt contents below:",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    OutlinedTextField(
                        value = pastedCookies,
                        onValueChange = { pastedCookies = it },
                        placeholder = {
                            Text(
                                text = "# Netscape HTTP Cookie File\n.instagram.com\tTRUE\t/\tTRUE\t...",
                                fontFamily = MonoFontFamily
                            )
                        },
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .testTag("paste_cookies_input")
                    )

                    Button(
                        onClick = { onSavePastedText(pastedCookies) },
                        enabled = pastedCookies.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("save_pasted_cookies_button")
                    ) {
                        Text("Save Pasted Cookies", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (showHelpDialog) {
        AlertDialog(
            onDismissRequest = { showHelpDialog = false },
            title = { Text(stringResource(R.string.cookie_sandbox_title)) },
            text = {
                Text(
                    text = "${stringResource(R.string.cookie_sandbox_body)}\n\nSign in once here and Horizon Download Manager automatically saves your session privately on-device.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(onClick = { showHelpDialog = false }) {
                    Text("Got it")
                }
            }
        )
    }
}
