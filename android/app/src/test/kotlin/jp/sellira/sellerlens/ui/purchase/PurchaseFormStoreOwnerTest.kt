package jp.sellira.sellerlens.ui.purchase

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PurchaseFormStoreOwnerTest {
    private class Probe : ViewModel() {
        var cleared = false
        override fun onCleared() {
            cleared = true
        }
    }

    private val factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = Probe() as T
    }

    private fun PurchaseFormStoreOwner.get(key: String): Probe =
        ViewModelProvider.create(this, factory)[key, Probe::class]

    @Test
    fun sameKeyGivesSameInstance() {
        val owner = PurchaseFormStoreOwner()
        assertSame(owner.get("new:d1"), owner.get("new:d1"))
    }

    @Test
    fun clearFormDiscardsInstancesAndNextGetIsFresh() {
        val owner = PurchaseFormStoreOwner()
        val first = owner.get("new:d1")
        owner.clearForm()
        assertTrue(first.cleared)
        val second = owner.get("new:d1")
        assertNotSame(first, second)
        assertFalse(second.cleared)
    }

    @Test
    fun clearingOwnerClearsChildren() {
        // 実機と同じく、所有者自身を親の保存場所(Activity の)に置いて、親を clear する。
        val parent = ViewModelStore()
        val ownerFactory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = PurchaseFormStoreOwner() as T
        }
        val owner = ViewModelProvider.create(parent, ownerFactory)[PurchaseFormStoreOwner::class]
        val child = owner.get("edit:x")
        assertFalse(child.cleared)
        parent.clear()
        assertTrue(child.cleared)
    }
}
