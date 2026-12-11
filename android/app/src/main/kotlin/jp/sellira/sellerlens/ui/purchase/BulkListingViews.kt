package jp.sellira.sellerlens.ui.purchase

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.store.BulkListingCoordinator

/**
 * 一括出品の進行。閉じられない全画面の重ね(戻るボタンでも外側のタップでも閉じない)。
 * 別ウィンドウなので、出ている間は下の画面(下部タブを含む)を操作できない。
 */
@Composable
fun BulkListingProgressOverlay(progress: BulkListingCoordinator.Progress) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                CircularProgressIndicator()
                Text(
                    stringResource(R.string.purchase_bulk_list_progress, progress.current, progress.total),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

/** 一括出品の結果。本文は縦にスクロールでき、閉じるのは「OK」だけ(失敗の一覧を見落として閉じないため)。 */
@Composable
fun BulkListingResultDialog(result: BulkListingCoordinator.Result, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(result.title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(result.summaryText) } },
        confirmButton = { TextButton(onClick = onOk) { Text(stringResource(R.string.common_ok)) } },
    )
}
