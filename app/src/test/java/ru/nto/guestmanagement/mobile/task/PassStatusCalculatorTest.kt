package ru.nto.guestmanagement.mobile.task

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.nto.guestmanagement.mobile.model.PassDetails
import ru.nto.guestmanagement.mobile.model.PassStatus
import ru.nto.guestmanagement.mobile.model.Scan
import ru.nto.guestmanagement.mobile.model.ScanDirection
import ru.nto.guestmanagement.mobile.model.Visitor
import ru.nto.guestmanagement.mobile.task.a2.calculatePassStatus
import java.time.LocalDateTime

class PassStatusCalculatorTest {

    private val visitor = Visitor(id = 1L, fullName = "Иванов Иван Иванович", organization = "ООО Ромашка")
    private val from = LocalDateTime.of(2026, 10, 14, 9, 0)
    private val to = LocalDateTime.of(2026, 10, 14, 18, 0)

    private fun pass(
        maxEntries: Int = 5,
        revokedAt: LocalDateTime? = null,
        validFrom: LocalDateTime = from,
        validTo: LocalDateTime = to,
    ) = PassDetails(
        id = 10L,
        qrCode = "QR-1",
        validFrom = validFrom,
        validTo = validTo,
        maxEntries = maxEntries,
        revokedAt = revokedAt,
        visitor = visitor,
    )

    private fun entry(at: LocalDateTime, id: Long = 1L) = Scan(id, at, ScanDirection.ENTRY)
    private fun exit(at: LocalDateTime, id: Long = 2L) = Scan(id, at, ScanDirection.EXIT)

    @Test
    fun `revoked pass is blocked`() {
        val now = LocalDateTime.of(2026, 10, 14, 12, 0)
        val status = calculatePassStatus(pass(revokedAt = LocalDateTime.of(2026, 10, 13, 8, 0)), emptyList(), now)
        assertEquals(PassStatus.BLOCKED, status)
    }

    @Test
    fun `before validFrom is not started`() {
        val now = from.minusSeconds(1)
        assertEquals(PassStatus.NOT_STARTED, calculatePassStatus(pass(), emptyList(), now))
    }

    @Test
    fun `exactly at validFrom is active`() {
        assertEquals(PassStatus.ACTIVE, calculatePassStatus(pass(), emptyList(), from))
    }

    @Test
    fun `inside period is active`() {
        val now = LocalDateTime.of(2026, 10, 14, 13, 30)
        assertEquals(PassStatus.ACTIVE, calculatePassStatus(pass(), emptyList(), now))
    }

    @Test
    fun `exactly at validTo is active`() {
        assertEquals(PassStatus.ACTIVE, calculatePassStatus(pass(), emptyList(), to))
    }

    @Test
    fun `after validTo is expired`() {
        assertEquals(PassStatus.EXPIRED, calculatePassStatus(pass(), emptyList(), to.plusSeconds(1)))
    }

    @Test
    fun `entries at limit are exhausted`() {
        val now = LocalDateTime.of(2026, 10, 14, 12, 0)
        val scans = listOf(
            entry(LocalDateTime.of(2026, 10, 14, 9, 30), 1L),
            entry(LocalDateTime.of(2026, 10, 14, 10, 0), 2L),
        )
        assertEquals(PassStatus.EXHAUSTED, calculatePassStatus(pass(maxEntries = 2), scans, now))
    }

    @Test
    fun `entries above limit are exhausted`() {
        val now = LocalDateTime.of(2026, 10, 14, 12, 0)
        val scans = listOf(
            entry(LocalDateTime.of(2026, 10, 14, 9, 30), 1L),
            entry(LocalDateTime.of(2026, 10, 14, 10, 0), 2L),
            entry(LocalDateTime.of(2026, 10, 14, 11, 0), 3L),
        )
        assertEquals(PassStatus.EXHAUSTED, calculatePassStatus(pass(maxEntries = 2), scans, now))
    }

    @Test
    fun `one entry below limit stays active`() {
        val now = LocalDateTime.of(2026, 10, 14, 12, 0)
        val scans = listOf(entry(LocalDateTime.of(2026, 10, 14, 9, 30), 1L))
        assertEquals(PassStatus.ACTIVE, calculatePassStatus(pass(maxEntries = 2), scans, now))
    }

    @Test
    fun `exits are not counted as entries`() {
        val now = LocalDateTime.of(2026, 10, 14, 12, 0)
        val scans = listOf(
            entry(LocalDateTime.of(2026, 10, 14, 9, 30), 1L),
            exit(LocalDateTime.of(2026, 10, 14, 9, 45), 2L),
            exit(LocalDateTime.of(2026, 10, 14, 10, 45), 3L),
        )
        assertEquals(PassStatus.ACTIVE, calculatePassStatus(pass(maxEntries = 2), scans, now))
    }

    @Test
    fun `future scans are not counted`() {
        val now = LocalDateTime.of(2026, 10, 14, 12, 0)
        val scans = listOf(
            entry(LocalDateTime.of(2026, 10, 14, 9, 30), 1L),
            entry(now.plusSeconds(1), 2L),
            entry(LocalDateTime.of(2026, 10, 14, 17, 0), 3L),
        )
        assertEquals(PassStatus.ACTIVE, calculatePassStatus(pass(maxEntries = 2), scans, now))
    }

    @Test
    fun `entry exactly at now is counted`() {
        val now = LocalDateTime.of(2026, 10, 14, 12, 0)
        val scans = listOf(
            entry(LocalDateTime.of(2026, 10, 14, 9, 30), 1L),
            entry(now, 2L),
        )
        assertEquals(PassStatus.EXHAUSTED, calculatePassStatus(pass(maxEntries = 2), scans, now))
    }

    @Test
    fun `revoked wins over expired`() {
        val now = to.plusDays(1)
        val revoked = pass(revokedAt = LocalDateTime.of(2026, 10, 14, 10, 0))
        assertEquals(PassStatus.BLOCKED, calculatePassStatus(revoked, emptyList(), now))
    }

    @Test
    fun `revoked wins over not started`() {
        val now = from.minusDays(1)
        val revoked = pass(revokedAt = LocalDateTime.of(2026, 10, 1, 10, 0))
        assertEquals(PassStatus.BLOCKED, calculatePassStatus(revoked, emptyList(), now))
    }

    @Test
    fun `expired wins over exhausted`() {
        val now = to.plusHours(1)
        val scans = listOf(
            entry(LocalDateTime.of(2026, 10, 14, 9, 30), 1L),
            entry(LocalDateTime.of(2026, 10, 14, 10, 0), 2L),
        )
        assertEquals(PassStatus.EXPIRED, calculatePassStatus(pass(maxEntries = 2), scans, now))
    }

    @Test
    fun `not started wins over exhausted`() {
        val now = from.minusHours(1)
        val scans = listOf(entry(from.minusHours(5), 1L))
        assertEquals(PassStatus.NOT_STARTED, calculatePassStatus(pass(maxEntries = 1), scans, now))
    }

    @Test
    fun `calculator does not depend on system time`() {
        val now = LocalDateTime.of(2026, 10, 14, 12, 0)
        val first = calculatePassStatus(pass(), emptyList(), now)
        val second = calculatePassStatus(pass(), emptyList(), now)
        assertEquals(first, second)
        assertEquals(PassStatus.ACTIVE, first)
    }
}
