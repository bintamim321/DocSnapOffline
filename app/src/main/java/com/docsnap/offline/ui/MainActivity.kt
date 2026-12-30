package com.docsnap.offline.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.docsnap.offline.DocSnapApp
import com.docsnap.offline.data.db.PageEntity
import com.docsnap.offline.data.db.PageStatus
import com.docsnap.offline.data.db.ProjectEntity
import com.docsnap.offline.data.storage.ProjectStorageManager
import com.docsnap.offline.ui.capture.CaptureScreen
import com.docsnap.offline.ui.preview.LivePreviewScreen
import com.docsnap.offline.ui.projects.ProjectsScreen
import com.docsnap.offline.ui.settings.ModelSettingsScreen
import com.docsnap.offline.ui.theme.DocSnapTheme
import com.docsnap.offline.worker.OcrQueueScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as DocSnapApp

        setContent {
            DocSnapTheme {
                val navController = rememberNavController()
                val scope = rememberCoroutineScope()
                val projects by app.database.projectDao().observeAll().collectAsState(initial = emptyList())

                LaunchedEffect(Unit) {
                    app.modelManager.syncBundledAssetsIfPresent()
                }

                NavHost(navController = navController, startDestination = "projects") {
                    composable("projects") {
                        ProjectsScreen(
                            projects = projects,
                            onCreateProject = { name ->
                                scope.launch(Dispatchers.IO) {
                                    val baseSlug = ProjectStorageManager.toSlug(name)
                                    val slug = if (app.database.projectDao().getBySlug(baseSlug) == null) {
                                        baseSlug
                                    } else {
                                        "${baseSlug}_${System.currentTimeMillis() % 10000}"
                                    }
                                    app.storage.documentFile(slug)
                                    val id = app.database.projectDao().insert(
                                        ProjectEntity(name = name, slug = slug)
                                    )
                                    withContext(Dispatchers.Main) {
                                        navController.navigate("capture/$id")
                                    }
                                }
                            },
                            onOpenCapture = { id -> navController.navigate("capture/$id") },
                            onOpenPreview = { id -> navController.navigate("preview/$id") },
                            onDeleteProject = { project ->
                                scope.launch(Dispatchers.IO) {
                                    app.database.projectDao().deleteById(project.id)
                                    app.storage.deleteProjectDir(project.slug)
                                }
                            },
                            onOpenSettings = { navController.navigate("settings") }
                        )
                    }

                    composable(
                        route = "capture/{projectId}",
                        arguments = listOf(navArgument("projectId") { type = NavType.LongType })
                    ) { backStack ->
                        val projectId = backStack.arguments?.getLong("projectId") ?: return@composable
                        val project = projects.firstOrNull { it.id == projectId }
                        val pages by app.database.pageDao().observeByProject(projectId).collectAsState(initial = emptyList())
                        if (project != null) {
                            CaptureScreen(
                                projectName = project.name,
                                pages = pages,
                                onBack = { navController.popBackStack() },
                                onOpenPreview = { navController.navigate("preview/$projectId") },
                                createNextRawFile = {
                                    withContext(Dispatchers.IO) {
                                        val nextSeq = app.database.pageDao().getMaxSequenceIndex(projectId) + 1
                                        nextSeq to app.storage.rawPageFile(project.slug, nextSeq)
                                    }
                                },
                                onPageCaptured = { seq, rawFile ->
                                    scope.launch(Dispatchers.IO) {
                                        val pageId = app.database.pageDao().insert(
                                            PageEntity(
                                                projectId = projectId,
                                                sequenceIndex = seq,
                                                status = PageStatus.PENDING,
                                                rawImagePath = rawFile.absolutePath
                                            )
                                        )
                                        OcrQueueScheduler.enqueuePage(this@MainActivity, projectId, pageId)
                                    }
                                },
                                onGalleryImported = { uri ->
                                    scope.launch(Dispatchers.IO) {
                                        val nextSeq = app.database.pageDao().getMaxSequenceIndex(projectId) + 1
                                        val dest = app.storage.rawPageFile(project.slug, nextSeq)
                                        contentResolver.openInputStream(uri)?.use { input ->
                                            FileOutputStream(dest).use { output -> input.copyTo(output) }
                                        }
                                        val pageId = app.database.pageDao().insert(
                                            PageEntity(
                                                projectId = projectId,
                                                sequenceIndex = nextSeq,
                                                status = PageStatus.PENDING,
                                                rawImagePath = dest.absolutePath
                                            )
                                        )
                                        OcrQueueScheduler.enqueuePage(this@MainActivity, projectId, pageId)
                                    }
                                }
                            )
                        }
                    }

                    composable(
                        route = "preview/{projectId}",
                        arguments = listOf(navArgument("projectId") { type = NavType.LongType })
                    ) { backStack ->
                        val projectId = backStack.arguments?.getLong("projectId") ?: return@composable
                        val project = projects.firstOrNull { it.id == projectId }
                        val pages by app.database.pageDao().observeByProject(projectId).collectAsState(initial = emptyList())
                        var markdownText by remember { mutableStateOf("") }

                        LaunchedEffect(project?.slug, pages) {
                            if (project != null) {
                                markdownText = withContext(Dispatchers.IO) {
                                    app.storage.documentFile(project.slug).readText(Charsets.UTF_8)
                                }
                            }
                        }

                        if (project != null) {
                            LivePreviewScreen(
                                projectName = project.name,
                                projectDir = app.storage.projectDir(project.slug),
                                markdownText = markdownText,
                                pages = pages,
                                onBack = { navController.popBackStack() },
                                onRetryPage = { page ->
                                    scope.launch(Dispatchers.IO) {
                                        app.database.pageDao().updateStatus(page.id, PageStatus.PENDING, null)
                                        OcrQueueScheduler.enqueuePage(this@MainActivity, projectId, page.id)
                                    }
                                },
                                onSkipPage = { page ->
                                    scope.launch(Dispatchers.IO) {
                                        app.committer.skipPageAndDrain(projectId, page.id)
                                    }
                                },
                                onDeletePage = { page ->
                                    scope.launch(Dispatchers.IO) {
                                        app.database.pageDao().deleteById(page.id)
                                        app.committer.rebuildDocument(projectId)
                                    }
                                },
                                onExportZip = {
                                    scope.launch(Dispatchers.IO) {
                                        val zip = app.exporter.exportAsZip(project.slug)
                                        val uri = FileProvider.getUriForFile(
                                            this@MainActivity,
                                            "${packageName}.fileprovider",
                                            zip
                                        )
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/zip"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        withContext(Dispatchers.Main) {
                                            startActivity(Intent.createChooser(share, "Share ${project.name}.zip"))
                                        }
                                    }
                                },
                                onExportSaf = { treeUri ->
                                    scope.launch(Dispatchers.IO) {
                                        val count = runCatching {
                                            app.exporter.exportToSafFolder(this@MainActivity, project.slug, treeUri)
                                        }.getOrDefault(0)
                                        withContext(Dispatchers.Main) {
                                            Toast.makeText(
                                                this@MainActivity,
                                                "Exported $count file(s) to selected folder",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                            )
                        }
                    }

                    composable("settings") {
                        var inventory by remember { mutableStateOf(app.modelManager.getInventory()) }
                        var status by remember { mutableStateOf<String?>(null) }
                        ModelSettingsScreen(
                            inventory = inventory,
                            statusMessage = status,
                            onBack = { navController.popBackStack() },
                            onImportZip = { uri ->
                                scope.launch {
                                    val count = runCatching {
                                        app.modelManager.importModelPackZip(uri)
                                    }.getOrElse { e ->
                                        status = "Import failed: ${e.message}"
                                        0
                                    }
                                    if (count > 0) {
                                        status = "Imported $count model file(s) offline."
                                    }
                                    inventory = app.modelManager.getInventory()
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
