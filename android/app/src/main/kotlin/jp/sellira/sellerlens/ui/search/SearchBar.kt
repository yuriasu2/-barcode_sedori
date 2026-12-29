package jp.sellira.sellerlens.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import jp.sellira.sellerlens.R
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import jp.sellira.sellerlens.ui.ios.IosSearchField
import jp.sellira.sellerlens.ui.ios.IosText
import jp.sellira.sellerlens.ui.theme.IosTheme

/**
 * 手入力の検索バー。キーボードは英数字(ISBN-10 の末尾の X を打てるように数字専用にしない)で、
 * 決定キーは「検索」。入力中だけ右に「キャンセル」(入力を空にしてフォーカスを外す)。
 * 検索後も入力は消さない(フォーカスだけ外してキーボードを閉じ、結果が見えるようにする)。
 */
@Composable
fun SearchBar(text: String, onTextChange: (String) -> Unit, onSubmit: (String) -> Unit, modifier: Modifier = Modifier) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IosSearchField(
            value = text,
            onValueChange = onTextChange,
            placeholder = stringResource(R.string.search_placeholder),
            modifier = Modifier.weight(1f),
            fieldModifier = Modifier.onFocusChanged { focused = it.isFocused },
            iconDescription = stringResource(R.string.search_icon_description),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Search,
            ),
            keyboardActions = KeyboardActions(onSearch = {
                onSubmit(text)
                focusManager.clearFocus()
            }),
        )
        if (focused) {
            IosText(
                stringResource(R.string.search_cancel),
                style = IosTheme.type.body,
                color = IosTheme.colors.tint,
                modifier = Modifier
                    .clickable(role = Role.Button) {
                        onTextChange("")
                        focusManager.clearFocus()
                    }
                    .padding(end = 8.dp),
            )
        }
    }
}
