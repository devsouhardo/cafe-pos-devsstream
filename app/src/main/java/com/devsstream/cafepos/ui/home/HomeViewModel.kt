package com.devsstream.cafepos.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.devsstream.cafepos.data.setup.SetupCheckRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
class HomeViewModel @Inject constructor(repository: SetupCheckRepository) : ViewModel() {

    val ready: StateFlow<Boolean> = repository.done
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    init {
        repository.start()
    }
}
