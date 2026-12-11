package jp.sellira.sellerlens.store

import jp.sellira.sellerlens.models.PurchaseListItem

/**
 * 「仕入れ内容」フォームを開く要求。[key] は同じ要求を二重に開かないための識別子
 * (新規は下書きの ID、編集は項目の ID)。値(商品名・価格など)は key に含めない。
 */
sealed interface PurchaseFormRequest {
    val key: String

    /** 検索結果などから足す。保存して初めて仕入れリストに入る下書き。 */
    data class New(val draft: PurchaseListItem) : PurchaseFormRequest {
        override val key get() = "new:" + draft.id
    }

    /** 仕入れリストの項目を編集する。 */
    data class Edit(val itemId: String) : PurchaseFormRequest {
        override val key get() = "edit:$itemId"
    }
}
