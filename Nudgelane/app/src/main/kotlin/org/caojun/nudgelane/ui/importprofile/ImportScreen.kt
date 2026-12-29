package org.caojun.nudgelane.ui.importprofile

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.caojun.nudgelane.ImportOutcome
import org.caojun.nudgelane.R
import org.caojun.nudgelane.core.outline.OutlineError
import org.caojun.qrscan.rememberQrScanLauncher

@Composable
fun ImportScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onSaved: (ImportOutcome.Saved) -> Unit,
    onImport: (String) -> ImportOutcome,
) {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val qrLauncher = rememberQrScanLauncher { result ->
        if (result != null) {
            text = result
            error = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.nav_back),
                )
            }
            Text(
                text = stringResource(R.string.import_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Text(
            text = stringResource(R.string.import_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                error = null
            },
            label = { Text(stringResource(R.string.import_hint)) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 160.dp),
            isError = error != null,
            supportingText = error?.let { message -> { Text(message) } },
        )

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                    if (clip.isNullOrEmpty()) {
                        error = context.getString(R.string.import_clipboard_empty)
                    } else {
                        text = clip
                        error = null
                    }
                },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.ContentPaste, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.import_paste))
            }
            OutlinedButton(
                onClick = { qrLauncher.launch() },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.QrCodeScanner, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.import_scan))
            }
        }

        Button(
            onClick = {
                when (val outcome = onImport(text)) {
                    is ImportOutcome.Rejected -> {
                        error = outlineErrorText(context, outcome.error, outcome.detail)
                    }

                    is ImportOutcome.Saved -> {
                        error = null
                        onSaved(outcome)
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
        ) {
            Text(stringResource(R.string.import_save))
        }
    }
}

private fun outlineErrorText(context: Context, error: OutlineError, detail: String?): String = when (error) {
    OutlineError.EMPTY_INPUT -> context.getString(R.string.error_empty_input)
    OutlineError.NOT_SS -> context.getString(R.string.error_not_ss)
    OutlineError.DYNAMIC_KEY_UNSUPPORTED -> context.getString(R.string.error_dynamic_key_unsupported)
    OutlineError.INVALID_ENCODING -> context.getString(R.string.error_invalid_encoding)
    OutlineError.INVALID_ENDPOINT -> context.getString(R.string.error_invalid_endpoint)
    OutlineError.MISSING_CREDENTIALS -> context.getString(R.string.error_missing_credentials)
    OutlineError.UNSUPPORTED_METHOD -> context.getString(R.string.error_unsupported_method, detail.orEmpty())
}
