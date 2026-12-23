package com.devsstream.cafepos.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.devsstream.cafepos.data.catalog.CatalogRepository
import com.devsstream.cafepos.domain.Catalog
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class RefreshState { RUNNING, SUCCEEDED, FAILED }

/** [catalog] is null until the first catalog has ever loaded. */
data class HomeState(val catalog: Catalog?, val refresh: RefreshState)

@HiltViewModel
class HomeViewModel @Inject constructor(private val catalogs: CatalogRepository) : ViewModel() {

    private val refresh = MutableStateFlow(RefreshState.RUNNING)

    val state: StateFlow<HomeState> = combine(catalogs.catalog, refresh, ::HomeState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState(null, RefreshState.RUNNING))

    init {
        refresh()
    }

    fun refresh() {
        refresh.value = RefreshState.RUNNING
        viewModelScope.launch {
            refresh.value = if (catalogs.refresh()) RefreshState.SUCCEEDED else RefreshState.FAILED
        }
    }
}
