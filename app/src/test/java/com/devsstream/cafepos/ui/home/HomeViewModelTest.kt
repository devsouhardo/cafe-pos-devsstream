package com.devsstream.cafepos.ui.home

import com.devsstream.cafepos.data.setup.SetupCheckRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `starts the setup check and becomes ready when it is saved`() = runTest {
        val done = MutableStateFlow(false)
        val repository = mockk<SetupCheckRepository>(relaxUnitFun = true) {
            every { this@mockk.done } returns done
        }

        val viewModel = HomeViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.ready.collect {} }

        verify(exactly = 1) { repository.start() }
        assertFalse(viewModel.ready.value)

        done.value = true
        assertTrue(viewModel.ready.value)
    }
}
