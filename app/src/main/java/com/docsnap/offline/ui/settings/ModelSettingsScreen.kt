package com.docsnap.offline.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.docsnap.offline.pipeline.ModelInventory

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSettingsScreen(
    inventory: ModelInventory,
    statusMessage: String?,
    onBack: () -> Unit,
    onImportZip: (Uri) -> Unit
) {
    val zipPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onImportZip(uri) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Offline Model Packs") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "DocSnap Offline has zero internet permissions. Models are either bundled at build time or imported once from local storage.",
                style = MaterialTheme.typography.bodyMedium
            )

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ModelRow("PP-DocLayout ONNX (Apache-2.0)", inventory.layoutModelAvailable, inventory.layoutModelName)
                    ModelRow("SLANet_plus Table ONNX (Apache-2.0)", inventory.tableModelAvailable, null)
                    ModelRow("Pix2Text-MFR Formula ONNX (MIT)", inventory.formulaModelAvailable, null)
                    ModelRow("Tesseract English (eng.traineddata)", inventory.tesseractEngAvailable, null)
                    ModelRow("Tesseract Bengali (ben.traineddata)", inventory.tesseractBenAvailable, null)
                }
            }

            Spacer(Modifier.height(4.dp))
            Button(
                onClick = { zipPicker.launch(arrayOf("application/zip", "application/octet-stream")) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Import Offline Model Pack (.zip)")
            }

            if (!statusMessage.isNullOrBlank()) {
                Text(statusMessage, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ModelRow(label: String, present: Boolean, detail: String?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = if (present) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (present) Color(0xFF0F6B5C) else Color.Gray
        )
        Column(modifier = Modifier.padding(start = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
            }
        }
    }
}
