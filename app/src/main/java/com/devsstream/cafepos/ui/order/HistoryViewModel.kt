package com.devsstream.cafepos.ui.order

import android.database.SQLException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.devsstream.cafepos.data.order.OrderDao
import com.devsstream.cafepos.data.order.OrderEntity
import com.devsstream.cafepos.data.order.OrderWithDetails
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HistoryState(
    /** Newest first. Null until it has been read from storage. */
    val orders: List<OrderEntity>? = null,
    /** The order that is open, or null while the list is shown. */
    val sale: OrderWithDetails? = null,
    /** The last Retry could not be saved. */
    val retryFailed: Boolean = false,
)

/** Follows storage, so every change made by an upload shows at once. */
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val dao: OrderDao,
    private val saved: SavedStateHandle,
) : ViewModel() {

    private val retryFailed = MutableStateFlow(false)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val sale = saved.getStateFlow<String?>(SELECTED, null)
        .flatMapLatest { id -> if (id == null) flowOf(null) else dao.observe(id) }

    val state: StateFlow<HistoryState> = combine(dao.observeHistory(), sale, retryFailed, ::HistoryState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryState())

    val unsynced: StateFlow<Int> = dao.observeUnsyncedCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun open(clientOrderId: String) = select(clientOrderId)

    fun close() = select(null)

    private fun select(clientOrderId: String?) {
        retryFailed.value = false
        saved[SELECTED] = clientOrderId
    }

    /** Only puts the order back in the upload queue, which UploadScheduler watches. */
    fun retry(clientOrderId: String) {
        retryFailed.value = false
        viewModelScope.launch {
            try {
                dao.retryUpload(clientOrderId)
            } catch (_: SQLException) {
                retryFailed.value = true
            }
        }
    }

    private companion object {
        /** The client id of the open order. */
        const val SELECTED = "selectedOrder"
    }
}
