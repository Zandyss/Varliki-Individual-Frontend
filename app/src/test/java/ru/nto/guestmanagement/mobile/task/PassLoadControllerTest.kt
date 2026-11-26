package ru.nto.guestmanagement.mobile.task

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.nto.guestmanagement.mobile.data.PassRepository
import ru.nto.guestmanagement.mobile.model.PassData
import ru.nto.guestmanagement.mobile.model.PassDetails
import ru.nto.guestmanagement.mobile.model.PassScreenState
import ru.nto.guestmanagement.mobile.model.Visitor
import ru.nto.guestmanagement.mobile.task.a3.PassLoadController
import java.time.LocalDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class PassLoadControllerTest {

    private fun data(name: String) = PassData(
        pass = PassDetails(
            id = 1L,
            qrCode = "QR-" + name,
            validFrom = LocalDateTime.of(2026, 10, 14, 9, 0),
            validTo = LocalDateTime.of(2026, 10, 14, 18, 0),
            maxEntries = 3,
            revokedAt = null,
            visitor = Visitor(1L, name, null),
        ),
        scans = emptyList(),
    )

    /** Репозиторий, который можно держать в полёте до явного разрешения. */
    private class FakeRepository : PassRepository {
        var callCount = 0
            private set

        private var gate: CompletableDeferred<Unit>? = null
        private var result: Result<PassData> = Result.failure(IllegalStateException("result not set"))

        fun answerWith(value: Result<PassData>) {
            result = value
        }

        fun holdNextCall() {
            gate = CompletableDeferred()
        }

        fun release(value: Result<PassData>) {
            result = value
            gate?.complete(Unit)
            gate = null
        }

        override suspend fun load(): Result<PassData> {
            callCount++
            gate?.await()
            return result
        }
    }

    @Test
    fun initialStateIsInitialLoading() = runTest {
        val repo = FakeRepository()
        val controller = PassLoadController(repo, this)
        assertEquals(PassScreenState.InitialLoading, controller.state.value)
        assertEquals(0, repo.callCount)
    }

    @Test
    fun startLoadsContentOnSuccess() = runTest {
        val repo = FakeRepository()
        val expected = data("Первый")
        repo.answerWith(Result.success(expected))
        val controller = PassLoadController(repo, this)

        controller.start()
        advanceUntilIdle()

        val state = controller.state.value as PassScreenState.Content
        assertSame(expected, state.data)
        assertFalse(state.isRefreshing)
        assertFalse(state.isOffline)
        assertEquals(1, repo.callCount)
    }

    @Test
    fun startShowsErrorMessageFromResult() = runTest {
        val repo = FakeRepository()
        repo.answerWith(Result.failure(RuntimeException("Сервер недоступен")))
        val controller = PassLoadController(repo, this)

        controller.start()
        advanceUntilIdle()

        assertEquals(PassScreenState.InitialError("Сервер недоступен"), controller.state.value)
    }

    @Test
    fun startFallsBackToDefaultErrorMessage() = runTest {
        val repo = FakeRepository()
        repo.answerWith(Result.failure(RuntimeException()))
        val controller = PassLoadController(repo, this)

        controller.start()
        advanceUntilIdle()

        assertEquals(PassScreenState.InitialError("Не удалось загрузить пропуск"), controller.state.value)
    }

    @Test
    fun secondStartDoesNotTriggerSecondRequest() = runTest {
        val repo = FakeRepository()
        repo.answerWith(Result.success(data("Первый")))
        val controller = PassLoadController(repo, this)

        controller.start()
        advanceUntilIdle()
        controller.start()
        advanceUntilIdle()

        assertEquals(1, repo.callCount)
    }

    @Test
    fun callsDuringRunningRequestAreIgnored() = runTest {
        val repo = FakeRepository()
        val controller = PassLoadController(repo, this)
        repo.holdNextCall()

        controller.start()
        advanceUntilIdle()
        controller.start()
        controller.refresh()
        controller.retry()
        advanceUntilIdle()

        assertEquals(1, repo.callCount)

        repo.release(Result.success(data("Первый")))
        advanceUntilIdle()
        assertTrue(controller.state.value is PassScreenState.Content)
    }

    @Test
    fun refreshKeepsOldDataAndShowsRefreshing() = runTest {
        val repo = FakeRepository()
        val first = data("Первый")
        repo.answerWith(Result.success(first))
        val controller = PassLoadController(repo, this)
        controller.start()
        advanceUntilIdle()

        repo.holdNextCall()
        controller.refresh()
        advanceUntilIdle()

        val during = controller.state.value as PassScreenState.Content
        assertSame(first, during.data)
        assertTrue(during.isRefreshing)
        assertFalse(during.isOffline)

        val second = data("Второй")
        repo.release(Result.success(second))
        advanceUntilIdle()

        val after = controller.state.value as PassScreenState.Content
        assertSame(second, after.data)
        assertFalse(after.isRefreshing)
        assertFalse(after.isOffline)
        assertEquals(2, repo.callCount)
    }

    @Test
    fun refreshFailureKeepsDataAndMarksOffline() = runTest {
        val repo = FakeRepository()
        val first = data("Первый")
        repo.answerWith(Result.success(first))
        val controller = PassLoadController(repo, this)
        controller.start()
        advanceUntilIdle()

        repo.answerWith(Result.failure(RuntimeException("Нет сети")))
        controller.refresh()
        advanceUntilIdle()

        val state = controller.state.value as PassScreenState.Content
        assertSame(first, state.data)
        assertFalse(state.isRefreshing)
        assertTrue(state.isOffline)
    }

    @Test
    fun successfulRefreshClearsOfflineFlag() = runTest {
        val repo = FakeRepository()
        repo.answerWith(Result.success(data("Первый")))
        val controller = PassLoadController(repo, this)
        controller.start()
        advanceUntilIdle()

        repo.answerWith(Result.failure(RuntimeException("Нет сети")))
        controller.refresh()
        advanceUntilIdle()
        assertTrue((controller.state.value as PassScreenState.Content).isOffline)

        val third = data("Третий")
        repo.answerWith(Result.success(third))
        controller.refresh()
        advanceUntilIdle()

        val state = controller.state.value as PassScreenState.Content
        assertSame(third, state.data)
        assertFalse(state.isOffline)
        assertFalse(state.isRefreshing)
    }

    @Test
    fun refreshOutsideContentIsIgnored() = runTest {
        val repo = FakeRepository()
        val controller = PassLoadController(repo, this)

        controller.refresh()
        advanceUntilIdle()
        assertEquals(0, repo.callCount)
        assertEquals(PassScreenState.InitialLoading, controller.state.value)

        repo.answerWith(Result.failure(RuntimeException("Ошибка")))
        controller.start()
        advanceUntilIdle()
        controller.refresh()
        advanceUntilIdle()
        assertEquals(1, repo.callCount)
    }

    @Test
    fun retryReloadsFromInitialError() = runTest {
        val repo = FakeRepository()
        repo.answerWith(Result.failure(RuntimeException("Ошибка")))
        val controller = PassLoadController(repo, this)
        controller.start()
        advanceUntilIdle()
        assertTrue(controller.state.value is PassScreenState.InitialError)

        repo.holdNextCall()
        controller.retry()
        advanceUntilIdle()
        assertEquals(PassScreenState.InitialLoading, controller.state.value)

        val loaded = data("Первый")
        repo.release(Result.success(loaded))
        advanceUntilIdle()

        val state = controller.state.value as PassScreenState.Content
        assertSame(loaded, state.data)
        assertEquals(2, repo.callCount)
    }

    @Test
    fun retryOutsideInitialErrorIsIgnored() = runTest {
        val repo = FakeRepository()
        repo.answerWith(Result.success(data("Первый")))
        val controller = PassLoadController(repo, this)

        controller.retry()
        advanceUntilIdle()
        assertEquals(0, repo.callCount)

        controller.start()
        advanceUntilIdle()
        controller.retry()
        advanceUntilIdle()
        assertEquals(1, repo.callCount)
    }

    @Test
    fun secondRefreshDuringRefreshIsIgnored() = runTest {
        val repo = FakeRepository()
        repo.answerWith(Result.success(data("Первый")))
        val controller = PassLoadController(repo, this)
        controller.start()
        advanceUntilIdle()

        repo.holdNextCall()
        controller.refresh()
        advanceUntilIdle()
        controller.refresh()
        advanceUntilIdle()
        assertEquals(2, repo.callCount)

        repo.release(Result.success(data("Второй")))
        advanceUntilIdle()
    }
}
