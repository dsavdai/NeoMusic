package com.elsterlee.neomusic

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AccountScreen(model: MusicModel) {
    val account = model.profile
    Column {
        TitleBar("账户", model::back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = BottomSpace)) {
            Row(Modifier.padding(horizontal = Inset, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                if (account?.avatar != null) {
                    AsyncImage(account.avatar, null, Modifier.size(72.dp).clip(CircleShape))
                } else Icon(Icons.Rounded.AccountCircle, null, Modifier.size(72.dp), tint = Muted.copy(.55f))
                Spacer(Modifier.width(16.dp))
                TextPair(account?.name ?: "未登录", if (account == null) "无需登录即可播放本地音乐" else "网易云音乐")
            }
            if (account == null) {
                MenuRow(Icons.AutoMirrored.Rounded.Login, "登录网易云音乐", "通过官方网站登录，获取个性化推荐") { model.open(Page.Login) }
            } else {
                MenuRow(Icons.Rounded.LibraryMusic, "我的云音乐歌单") { model.select(Tab.LIBRARY) }
                MenuRow(Icons.AutoMirrored.Rounded.Logout, "退出登录", arrow = false) { model.sheet = Sheet.Logout }
            }
            MenuRow(Icons.Rounded.Refresh, "刷新推荐和歌单", arrow = false) {
                model.refresh()
                model.select(Tab.HOME)
            }
            Heading("关于 NeoMusic")
            Note("Android 版 ${BuildConfig.VERSION_NAME} · 个人学习与交流\n\n非官方第三方客户端，与网易云音乐无隶属或授权关系。在线内容和播放权限取决于账号、地区及服务可用性。")
            Note("登录状态由应用内的系统 WebView 保存。歌单、收藏和历史记录保存在本机，同一设备的不同登录账号共享，不会写入云端。")
            MenuRow(Icons.Rounded.Description, "开源许可") { model.open(Page.Notice("GNU GPL v3", "GPL-3.0.txt")) }
            MenuRow(Icons.Rounded.Code, "项目与第三方来源") { model.open(Page.Notice("项目与第三方来源", "Notices.txt")) }
            MenuRow(Icons.Rounded.CloudQueue, "云音乐接口来源") { model.open(Page.Notice("云音乐接口来源", "NeteaseSourceNotices.txt")) }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, Modifier.padding(horizontal = Inset, vertical = 8.dp), color = Muted, fontSize = 14.sp, lineHeight = 22.sp)
}

@Composable
fun NoticeScreen(model: MusicModel, page: Page.Notice) {
    val context = LocalContext.current
    val notice by produceState("", page.asset) {
        value = withContext(Dispatchers.IO) {
            context.assets.open(page.asset).bufferedReader().use { it.readText() }
        }
    }
    Column {
        TitleBar(page.title, model::back)
        Column(Modifier.verticalScroll(rememberScrollState())) { Note(notice) }
    }
}

private const val LOGIN_URL = "https://music.163.com/"

internal fun trustedLoginPage(url: Uri): Boolean {
    val host = url.host?.lowercase() ?: return false
    return url.scheme == "https" && (host == "music.163.com" || host.endsWith(".music.163.com") ||
        host == "reg.163.com" || host.endsWith(".reg.163.com"))
}

// Authentication stays in the official web page. No JavaScript bridge or password field in NeoMusic.
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(model: MusicModel) {
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    val available = remember { runCatching { WebView.getCurrentWebViewPackage() }.getOrNull() != null }
    var attempt by remember { mutableIntStateOf(0) }
    Column {
        TitleBar("登录网易云音乐", model::back) {
            TextButton({ model.verifyLogin() }, enabled = !model.checking && available) {
                Text(if (model.checking) "验证中" else "完成")
            }
        }
        Note(model.loginError ?: "请在 music.163.com 官网登录，可双指缩放。登录后轻点右上角「完成」。")
        when {
            !available -> EmptyBlock(Icons.Rounded.Language, "系统 WebView 不可用", "请启用或更新 Android 系统 WebView。")
            failed -> Failed { failed = false; attempt++ }
            else -> key(attempt) {
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                AndroidView(
                    factory = { context ->
                        WebView(context).apply {
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                allowFileAccess = false
                                allowContentAccess = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                builtInZoomControls = true
                                displayZoomControls = false
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                userAgentString = userAgentString
                                    .replace(Regex("Linux; Android [^)]*"), "X11; Linux x86_64")
                                    .replace(" Mobile", "")
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                    request.isForMainFrame && !trustedLoginPage(request.url)

                                override fun onPageFinished(view: WebView, url: String) { loading = false }
                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                    if (request.isForMainFrame) failed = true
                                }
                            }
                            loadUrl(LOGIN_URL)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { it.stopLoading(); it.destroy() },
                )
            }
        }
    }
}
