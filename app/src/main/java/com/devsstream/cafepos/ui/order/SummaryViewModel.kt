package com.devsstream.cafepos.ui.order

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.devsstream.cafepos.data.order.DailySummary
import com.devsstream.cafepos.data.order.OrderDao
import com.devsstream.cafepos.data.time.ServerClock
import com.devsstream.cafepos.domain.businessDate
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class SummaryState(
    /** The day shown. Null when none is picked and server time is not known. */
    val date: String?,
    /** The server's day now, or null when server time is not known. */
    val today: String?,
    /** The totals of [date]. */
    val summary: DailySummary?,
)

/** Follows storage, so sales and uploads show at once. */
@HiltViewModel
class SummaryViewModel @Inject constructor(
    private val dao: OrderDao,
    private val clock: ServerClock,
    private val saved: SavedStateHandle,
) : ViewModel() {

    /** Read again every second, for midnight and for the first server reply after a reboot. */
    private val today = flow {
        while (true) {
            emit(clock.now()?.let(::businessDate))
            delay(1_000)
        }
    }.distinctUntilChanged()

    /** Null until it has been read from storage. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<SummaryState?> = combine(saved.getStateFlow<String?>(PICKED, null), today, ::Pair)
        .flatMapLatest { (picked, today) ->
            val date = picked ?: today
            if (date == null) {
                flowOf(SummaryState(null, null, null))
            } else {
                dao.observeSummary(date).map { SummaryState(date, today, it) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Picking today goes back to following the server's day. */
    fun pick(date: String) {
        saved[PICKED] = date.takeIf { it != state.value?.today }
    }

    fun followToday() {
        saved[PICKED] = null
    }

    private companion object {
        const val PICKED = "pickedDate"
    }
}
