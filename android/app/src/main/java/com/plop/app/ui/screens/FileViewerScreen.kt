package com.plop.app.ui.screens

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.SaveAs
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.plop.app.data.model.FileMeta
import com.plop.app.data.model.Formatters
import com.plop.app.data.repo.PlopRepository
import com.plop.app.ui.components.InfoBanner
import com.plop.app.ui.components.PondCard
import com.plop.app.ui.components.SafeMarkdownView
import com.plop.app.ui.theme.PondColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

data class FileViewerTarget(
    val isDrop: Boolean,
    val parentId: String,
    val file: FileMeta,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileViewerScreen(
    repository: PlopRepository,
    target: FileViewerTarget,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var localFile by remember(target) { mutableStateOf<File?>(null) }
    var loading by remember(target) { mutableStateOf(true) }
    var errorMsg by remember(target) { mutableStateOf<String?>(null) }
    var toastMsg by remember(target) { mutableStateOf<String?>(null) }
    var showSaveMenu by remember { mutableStateOf(false) }

    val saveAsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        val f = localFile ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        f.inputStream().use { inp -> inp.copyTo(out) }
                    } ?: error("Could not open selected destination.")
                }
            }.onSuccess {
                toastMsg = "Saved file."
            }.onFailure {
                toastMsg = it.message ?: "Could not save file."
            }
        }
    }

    LaunchedEffect(target) {
        loading = true
        errorMsg = null
        try {
            val apiPath = repository.fileApiPath(target.isDrop, target.parentId, target.file.id, download = false)
            localFile = withContext(Dispatchers.IO) {
                repository.downloadFile(apiPath, target.file.name, target.file.sha256)
            }
        } catch (t: Throwable) {
            errorMsg = t.message ?: "Failed to load file."
        } finally {
            loading = false
        }
    }

    fun launchSaveAs() {
        runCatching {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = target.file.display_mime.ifBlank { "*/*" }
                putExtra(Intent.EXTRA_TITLE, Formatters.sanitizeFilename(target.file.name))
            }
            saveAsLauncher.launch(intent)
        }.onFailure {
            toastMsg = "File picker unavailable on this device."
        }
    }

    fun saveToDownloads() {
        val f = localFile ?: return
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val safeName = Formatters.sanitizeFilename(target.file.name)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                            put(MediaStore.Downloads.MIME_TYPE, target.file.display_mime)
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Plop")
                        }
                        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                            ?: error("Could not create Downloads entry.")
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            f.inputStream().use { inp -> inp.copyTo(out) }
                        } ?: error("Could not open Downloads output stream.")
                    } else {
                        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        dir.mkdirs()
                        f.copyTo(File(dir, safeName), overwrite = true)
                    }
                }
            }.onSuccess {
                toastMsg = "Saved to Downloads/Plop."
            }.onFailure {
                toastMsg = it.message ?: "Could not save file."
            }
        }
    }

    fun shareFile() {
        val f = localFile ?: return
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = target.file.display_mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, target.file.name))
        }.onFailure {
            toastMsg = "Could not share file."
        }
    }

    Scaffold(
        containerColor = PondColors.Canvas,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = PondColors.Canvas),
                title = {
                    Column {
                        Text(
                            target.file.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            "${Formatters.formatBytes(target.file.bytes)} · ${target.file.display_mime}",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { showSaveMenu = true }, enabled = localFile != null) {
                            Icon(Icons.Rounded.Download, contentDescription = "Save options")
                        }
                        DropdownMenu(
                            expanded = showSaveMenu,
                            onDismissRequest = { showSaveMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text("Save As…", style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            "Choose folder, Drive, Nextcloud…",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                },
                                leadingIcon = { Icon(Icons.Rounded.SaveAs, contentDescription = null) },
                                onClick = {
                                    showSaveMenu = false
                                    launchSaveAs()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Save to Downloads/Plop") },
                                leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                                onClick = {
                                    showSaveMenu = false
                                    saveToDownloads()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Share to app…") },
                                leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                                onClick = {
                                    showSaveMenu = false
                                    shareFile()
                                },
                            )
                        }
                    }
                    IconButton(onClick = { shareFile() }, enabled = localFile != null) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share file")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!toastMsg.isNullOrBlank()) {
                InfoBanner(text = toastMsg!!, isSuccess = toastMsg!!.startsWith("Saved"))
            }
            when {
                loading -> {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = PondColors.Matcha)
                    }
                }
                errorMsg != null -> InfoBanner(text = errorMsg!!, isError = true)
                localFile != null -> FilePreviewBody(file = localFile!!, meta = target.file)
            }
        }
    }
}

private const val MAX_TEXT_PREVIEW_BYTES: Long = 2L * 1024L * 1024L

@Composable
private fun FilePreviewBody(file: File, meta: FileMeta) {
    val mime = meta.display_mime.lowercase()
    val lowerName = meta.name.lowercase()
    val isMarkdown = mime == "text/markdown" || lowerName.endsWith(".md") || lowerName.endsWith(".markdown")
    val isCsv = mime == "text/csv" || lowerName.endsWith(".csv")
    val isJson = mime == "application/json" || lowerName.endsWith(".json")
    val isText = mime.startsWith("text/") || lowerName.endsWith(".txt") || lowerName.endsWith(".log")

    when {
        mime == "application/pdf" || lowerName.endsWith(".pdf") -> PdfPreviewCard(file)
        mime.startsWith("image/") -> ImagePreviewCard(file, meta.name)
        isMarkdown || isCsv || isJson || isText -> {
            val tooLarge = remember(file) { file.length() > MAX_TEXT_PREVIEW_BYTES }
            if (tooLarge) {
                PondCard {
                    Text("File is too large for inline preview (${Formatters.formatBytes(file.length())}).", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text("Use Save or Share in the top bar to open this file with another app.", style = MaterialTheme.typography.bodySmall)
                }
            } else {
                var loadedText by remember(file) { mutableStateOf<String?>(null) }
                LaunchedEffect(file) {
                    loadedText = withContext(Dispatchers.IO) {
                        runCatching { file.readText() }.getOrDefault("")
                    }
                }
                val text = loadedText
                if (text == null) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), color = PondColors.Matcha)
                    }
                } else {
                    when {
                        isMarkdown -> PondCard { SafeMarkdownView(markdown = text) }
                        isCsv -> {
                            val rows = remember(text) { Formatters.parseCsv(text) }
                            CsvPreviewCard(rows)
                        }
                        isJson -> {
                            val pretty = remember(text) {
                                runCatching {
                                    val p = Json { prettyPrint = true }
                                    p.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), Json.parseToJsonElement(text))
                                }.getOrDefault(text)
                            }
                            PondCard(containerColor = PondColors.Well) {
                                Box(Modifier.horizontalScroll(rememberScrollState())) {
                                    Text(pretty, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp)
                                }
                            }
                        }
                        else -> PondCard(containerColor = PondColors.Well) {
                            Text(text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                    }
                }
            }
        }
        else -> {
            PondCard {
                Text("Preview unavailable for ${meta.display_mime}.", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text("Use Save or Share in the top bar to open this file with another app.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ImagePreviewCard(file: File, name: String) {
    PondCard(contentPadding = 8.dp) {
        AsyncImage(
            model = file,
            contentDescription = name,
            contentScale = ContentScale.FillWidth,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp)),
        )
    }
}

@Composable
private fun CsvPreviewCard(rows: List<List<String>>) {
    if (rows.isEmpty()) {
        InfoBanner(text = "CSV file is empty.")
        return
    }
    val colCount = rows.maxOf { it.size }.coerceAtLeast(1)
    PondCard(contentPadding = 8.dp) {
        Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
            rows.forEachIndexed { rIdx, row ->
                val isHeader = rIdx == 0
                Row(
                    modifier = Modifier
                        .background(if (isHeader) PondColors.Well else Color.Transparent)
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                ) {
                    for (c in 0 until colCount) {
                        Text(
                            text = row.getOrNull(c).orEmpty(),
                            fontSize = 12.sp,
                            fontWeight = if (isHeader) FontWeight.Bold else FontWeight.Normal,
                            color = PondColors.Ink,
                            modifier = Modifier
                                .widthIn(min = 90.dp, max = 220.dp)
                                .padding(horizontal = 8.dp),
                        )
                    }
                }
                HorizontalDivider(color = PondColors.Border, thickness = 0.75.dp)
            }
        }
    }
}

@Composable
private fun PdfPreviewCard(file: File) {
    var pageIndex by remember(file) { mutableIntStateOf(0) }
    var pageCount by remember(file) { mutableIntStateOf(0) }
    var rendered by remember(file) { mutableStateOf<Bitmap?>(null) }
    var errorMsg by remember(file) { mutableStateOf<String?>(null) }

    LaunchedEffect(file, pageIndex) {
        val outcome = withContext(Dispatchers.IO) {
            runCatching {
                val head = ByteArray(5)
                val read = file.inputStream().use { it.read(head) }
                if (read < 5 || !Formatters.hasPdfHeader(head)) {
                    error("File does not have a valid %PDF- header.")
                }
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        val count = renderer.pageCount
                        if (count <= 0) error("PDF contains no pages.")
                        val clamped = pageIndex.coerceIn(0, count - 1)
                        renderer.openPage(clamped).use { page ->
                            val scale = 2
                            val bmp = Bitmap.createBitmap(
                                (page.width * scale).coerceAtMost(2000),
                                (page.height * scale).coerceAtMost(2800),
                                Bitmap.Config.ARGB_8888,
                            )
                            bmp.eraseColor(android.graphics.Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            Pair(count, bmp)
                        }
                    }
                }
            }
        }
        outcome.onSuccess { (count, bmp) ->
            pageCount = count
            rendered = bmp
            errorMsg = null
        }.onFailure {
            errorMsg = it.message ?: "PDF preview failed."
        }
    }

    if (errorMsg != null) {
        InfoBanner(text = errorMsg!!, isError = true)
        return
    }

    PondCard(contentPadding = 10.dp) {
        if (pageCount > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { pageIndex = (pageIndex - 1).coerceAtLeast(0) },
                    enabled = pageIndex > 0,
                ) {
                    Icon(Icons.Rounded.ChevronLeft, contentDescription = "Previous page")
                }
                Text("Page ${pageIndex + 1} of $pageCount", style = MaterialTheme.typography.labelMedium)
                IconButton(
                    onClick = { pageIndex = (pageIndex + 1).coerceAtMost(pageCount - 1) },
                    enabled = pageIndex < pageCount - 1,
                ) {
                    Icon(Icons.Rounded.ChevronRight, contentDescription = "Next page")
                }
            }
        }
        val bmp = rendered
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "PDF page ${pageIndex + 1}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, PondColors.Border, RoundedCornerShape(10.dp))
                    .clip(RoundedCornerShape(10.dp)),
            )
        } else {
            Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), color = PondColors.Matcha)
            }
        }
    }
}
