package jp.sellira.sellerlens.ui.purchase

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

/**
 * 「仕入れ内容」フォームの ViewModel を入れる子の保存場所。Activity の保存場所に置いて、画面の作り直し
 * (回転・暗い画面・文字の大きさ)では残す。フォームを閉じたら [clearForm] で捨てる。
 * これで開くたびに新しい ViewModel になり、閉じれば `onCleared` で通信が止まる。
 */
class PurchaseFormStoreOwner : ViewModel(), ViewModelStoreOwner {
    override val viewModelStore: ViewModelStore = ViewModelStore()

    fun clearForm() {
        viewModelStore.clear()
    }

    override fun onCleared() {
        viewModelStore.clear()
    }
}
