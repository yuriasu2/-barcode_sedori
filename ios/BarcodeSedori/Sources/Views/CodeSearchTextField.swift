import SwiftUI
import UIKit

/// 検索タブのコード入力欄。日本語キーボードの数字モード(テンキー配列)で開く。
///
/// SwiftUIのTextFieldは最後に使ったキーボードで開くため、英語・ローマ字だと数字が横一列に
/// なる。開くキーボードを選ぶ手段(textInputModeの上書き)がUIKitにしか無いので自前で包む。
/// numberPadは検索キーが無く、ISBN-10の"X"も打てないため使わない。
struct CodeSearchTextField: UIViewRepresentable {
    let placeholder: String
    @Binding var text: String
    @Binding var isFocused: Bool
    let onSubmit: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UITextField {
        let field = JapaneseInputTextField()
        field.placeholder = placeholder
        field.font = .preferredFont(forTextStyle: .body)
        field.adjustsFontForContentSizeCategory = true
        field.keyboardType = .numbersAndPunctuation
        field.returnKeyType = .search
        field.delegate = context.coordinator
        field.addTarget(context.coordinator, action: #selector(Coordinator.textChanged(_:)), for: .editingChanged)
        // 長い入力で欄が広がってキャンセルボタンを押し出さないようにする。
        field.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        field.setContentHuggingPriority(.required, for: .vertical)
        return field
    }

    func updateUIView(_ field: UITextField, context: Context) {
        context.coordinator.parent = self
        if (field.text ?? "") != text { field.text = text }
        if !isFocused, field.isFirstResponder { field.resignFirstResponder() }
    }

    final class Coordinator: NSObject, UITextFieldDelegate {
        var parent: CodeSearchTextField

        init(_ parent: CodeSearchTextField) { self.parent = parent }

        @objc func textChanged(_ field: UITextField) { parent.text = field.text ?? "" }

        func textFieldDidBeginEditing(_ field: UITextField) { parent.isFocused = true }

        func textFieldDidEndEditing(_ field: UITextField) {
            // 変換中の文字が確定して終わる場合があるため、最後の内容を反映する。
            let current = field.text ?? ""
            if parent.isFocused {
                if parent.text != current { parent.text = current }
                parent.isFocused = false
            }
        }

        func textFieldShouldReturn(_ field: UITextField) -> Bool {
            field.resignFirstResponder()
            parent.onSubmit()
            return true
        }
    }
}

/// 日本語キーボードがあれば優先して開く。無ければ通常どおり(最後に使ったもの)。
/// 開いた後に地球儀キーで切り替えることはできる。
/// かなとローマ字の両方がある端末では、iOSが最後に使ったほうを選ぶ(こちらからは指定できない)。
private final class JapaneseInputTextField: UITextField {
    override var textInputMode: UITextInputMode? {
        UITextInputMode.activeInputModes.first { $0.primaryLanguage?.hasPrefix("ja") == true } ?? super.textInputMode
    }
}
