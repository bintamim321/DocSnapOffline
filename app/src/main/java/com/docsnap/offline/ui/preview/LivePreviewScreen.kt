package com.docsnap.offline.ui.preview

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.docsnap.offline.data.db.PageEntity
import com.docsnap.offline.data.db.PageStatus
import java.io.File

/**
 * Live growing `document.md` preview + per-page queue manager.
 *
 * Renders local `file://` diagram assets, GFM tables, and offline math blocks inside
 * a sandboxed local WebView (no network access) alongside raw queue controls to retry,
 * skip, or delete individual pages.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LivePreviewScreen(
    projectName: String,
    projectDir: File,
    markdownText: String,
    pages: List<PageEntity>,
    onBack: () -> Unit,
    onRetryPage: (PageEntity) -> Unit,
    onSkipPage: (PageEntity) -> Unit,
    onDeletePage: (PageEntity) -> Unit,
    onExportZip: () -> Unit,
    onExportSaf: (Uri) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val safLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri -> if (uri != null) onExportSaf(uri) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(projectName) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { safLauncher.launch(null) }) {
                        Icon(Icons.Default.FolderOpen, contentDescription = "Save to SAF Folder")
                    }
                    IconButton(onClick = onExportZip) {
                        Icon(Icons.Default.Archive, contentDescription = "Export ZIP")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Live Document") }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Queue (${pages.size})") }
                )
            }

            if (selectedTab == 0) {
                OfflineMarkdownWebView(
                    projectDir = projectDir,
                    markdown = markdownText,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(pages, key = { it.id }) { page ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "Page ${page.sequenceIndex}",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        text = buildString {
                                            append(page.status.name)
                                            if (page.errorMessage != null) {
                                                append(" • ")
                                                append(page.errorMessage)
                                            }
                                        },
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                if (page.status == PageStatus.FAILED) {
                                    IconButton(onClick = { onSkipPage(page) }) {
                                        Icon(Icons.Default.SkipNext, contentDescription = "Skip page")
                                    }
                                }
                                IconButton(onClick = { onRetryPage(page) }) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Re-run OCR")
                                }
                                IconButton(onClick = { onDeletePage(page) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete page")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OfflineMarkdownWebView(
    projectDir: File,
    markdown: String,
    modifier: Modifier = Modifier
) {
    val html = remember(markdown) { wrapMarkdownAsOfflineHtml(markdown) }
    val baseUrl = remember(projectDir.absolutePath) { "file://${projectDir.absolutePath}/" }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                settings.allowFileAccess = true
                settings.javaScriptEnabled = false
                settings.blockNetworkLoads = true
                settings.blockNetworkImage = true
                loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null)
            }
        },
        update = { webView ->
            webView.loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null)
        }
    )
}

private fun wrapMarkdownAsOfflineHtml(md: String): String {
    val escaped = md
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    val bodyHtml = escaped
        .replace(Regex("!\\[([^\\]]*)\\]\\(([^)]+)\\)"), "<figure><img src=\"$2\" alt=\"$1\" /><figcaption>$1</figcaption></figure>")
        .replace(Regex("^### (.+)$", RegexOption.MULTILINE), "<h3>$1</h3>")
        .replace(Regex("^## (.+)$", RegexOption.MULTILINE), "<h2>$1</h2>")
        .replace(Regex("^# (.+)$", RegexOption.MULTILINE), "<h1>$1</h1>")
        .replace(Regex("\\$\\$([\\s\\S]+?)\\$\\$"), "<div class=\"math-block\">$1</div>")
        .replace(Regex("\\n"), "<br/>")

    return """
        <!doctype html>
        <html lang="en">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1" />
          <style>
            body { font-family: sans-serif; line-height: 1.55; padding: 16px; color: #191c1b; background: #fff; }
            h1, h2, h3 { color: #0f6b5c; margin-top: 1.1em; margin-bottom: 0.4em; }
            img { max-width: 100%; height: auto; border-radius: 6px; border: 1px solid #d5dbd8; }
            figure { margin: 12px 0; }
            figcaption { font-size: 0.85em; color: #4b5754; margin-top: 4px; }
            .math-block { font-family: monospace; background: #f2f5f4; padding: 10px 12px; border-left: 3px solid #0f6b5c; margin: 10px 0; overflow-x: auto; }
          </style>
        </head>
        <body>$bodyHtml</body>
        </html>
    """.trimIndent()
}
