package jp.sellira.sellerlens.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.R
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.store.ListingSettingsStore

/**
 * 出品説明文テンプレート(コンディション 5 種)。入力のたびに保存する。
 * 入力欄は画面の中に持った文字列を表示に使い、変更のたびに store へ書く
 * (store の値を直結すると、日本語の変換中に文字が飛ぶことがあるため)。
 */
@Composable
fun ListingTemplateSettingsScreen(store: ListingSettingsStore, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxSize()) {
        SettingsScreenHeader(stringResource(R.string.settings_listing_templates), onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            ListingConditionType.entries.forEach { condition ->
                var text by rememberSaveable(condition.wire) { mutableStateOf(store.template(condition)) }
                SectionTitle(condition.displayName, modifier = Modifier.padding(top = 16.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        store.setTemplate(condition, it)
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp),
                )
            }
            Text(
                text = stringResource(R.string.listing_template_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp, bottom = 16.dp),
            )
        }
    }
}
