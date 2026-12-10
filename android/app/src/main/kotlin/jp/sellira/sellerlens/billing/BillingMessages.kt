package jp.sellira.sellerlens.billing

/** 課金まわりの利用者向け文言。 */
object BillingMessages {
    const val PENDING_SYNC =
        "購入状態を確認しています。再購入は不要です。通信環境をご確認のうえ、しばらくしてから再度お試しください。"
    const val PENDING_NOTE =
        "購入状態を確認しています。再購入は不要です。「購入を復元」から再確認できます。"
    const val PURCHASE_FAILED = "購入を完了できませんでした。通信環境をご確認のうえ再度お試しください。"
    const val PURCHASE_AWAITING = "購入は承認待ちです。完了後に自動で反映されます。"
    const val RESTORE_FAILED = "復元を完了できませんでした。通信環境をご確認のうえ再度お試しください。"
    const val RESTORED = "購入を復元しました。"
    const val RESTORE_NOT_ACTIVE = "購入履歴を確認しましたが、現在有効なPro契約はありません。"
    const val RESTORE_NOT_FOUND = "このGoogle Playアカウントに復元できる購入が見つかりませんでした。"
}
