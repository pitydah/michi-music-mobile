package org.michimusic.mobile.rules

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val testDispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(testDispatcher)
    }

    override fun finished(description: Description) {
        // Never leave Dispatchers.Main absent: a coroutine cancelled by a test may
        // resume its cancellation continuation after that test has finished. A fresh
        // test dispatcher absorbs that continuation instead of throwing
        // "Dispatchers.Main was accessed ... after resetMain()" into the next class.
        Dispatchers.setMain(StandardTestDispatcher())
    }
}
