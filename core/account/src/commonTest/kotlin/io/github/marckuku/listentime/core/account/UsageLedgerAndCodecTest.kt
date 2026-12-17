package io.github.marckuku.listentime.core.account

import io.github.marckuku.listentime.core.model.Credentials
import io.github.marckuku.listentime.core.model.Quota
import io.github.marckuku.listentime.core.model.XmlyException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class UsageLedgerAndCodecTest {
    private val credentials = Credentials("10001&token_secret_value", "device-ios-001")

    @Test
    fun snapshotRoundTripPreservesAccountsAndLedger() {
        val quota = Quota(7200L, newDevice = false, checkedAt = Instant.fromEpochMilliseconds(1_700_000_000_000L))
        val receipt = DebitEntry(
            operationId = "op-1",
            trackId = "xmly:998877",
            taskId = "task-1",
            seconds = 120,
            balanceBefore = 7200L,
            balanceAfter = 7080L,
            createdAt = 1_700_000_000_000L,
            state = DebitState.Confirmed,
        )
        val record = AccountRecord(
            identity = credentials.identity,
            uid = credentials.uid,
            deviceHint = "...-001",
            credentials = credentials,
            quota = quota,
            rewardPaused = true,
            usage = UsageState(debtSeconds = 12.5, pending = null, uncertain = false, receipts = listOf(receipt)),
        )
        val snapshot = AccountSnapshot(records = listOf(record), primaryIdentity = credentials.identity, autoClaim = true)

        val encoded = AccountSnapshotCodec.encode(snapshot)
        val decoded = AccountSnapshotCodec.decode(encoded)

        assertEquals(snapshot.primaryIdentity, decoded.primaryIdentity)
        assertEquals(true, decoded.autoClaim)
        assertEquals(1, decoded.records.size)
        val restored = decoded.records.single()
        assertEquals(credentials, restored.credentials)
        assertEquals(quota, restored.quota)
        assertEquals(12.5, restored.usage.debtSeconds)
        assertEquals(listOf(receipt), restored.usage.receipts)
    }

    @Test
    fun meteringChargesElapsedPlayingTimeAndJournalsBeforeDebit() = runTest {
        var nowNanos = 1_000_000_000L
        var nowMillis = 1_700_000_000_000L
        var serverRemaining = 3600L
        val debits = mutableListOf<Int>()

        val store = InMemoryUsageStore(credentials)
        val service = object : UsageService {
            override suspend fun quota(credentials: Credentials): Quota =
                Quota(serverRemaining, false, Instant.fromEpochMilliseconds(nowMillis))

            override suspend fun debit(credentials: Credentials, seconds: Int, newDevice: Boolean): Quota {
                debits += seconds
                serverRemaining -= seconds
                return Quota(serverRemaining, newDevice, Instant.fromEpochMilliseconds(nowMillis))
            }
        }
        val ledger = UsageLedger(
            store = store,
            service = service,
            locks = BalanceLocks(),
            monotonicNanos = { nowNanos },
            clock = { nowMillis },
            newId = { "op-${debits.size + 1}" },
            sleep = {},
        )

        ledger.startWatch(credentials.identity, "55555", requiresReward = true, speed = 1.0)
        ledger.recordPlaybackState(playing = true, buffering = false, speed = 1.0)

        // Advance 45 seconds of real playback.
        nowNanos += 45_000_000_000L
        ledger.recordPlaybackState(playing = false, buffering = false)
        // Advance 30 seconds while paused; paused time must never accrue debt.
        nowNanos += 30_000_000_000L

        ledger.stopWatch()

        assertEquals(listOf(45), debits)
        assertEquals(3555L, serverRemaining)
        assertEquals(0.0, ledger.debt(credentials.identity))
        assertFalse(ledger.isBlocked(credentials.identity))
    }

    @Test
    fun prepayIsIdempotentPerTaskId() = runTest {
        var remaining = 1000L
        var debitCalls = 0
        val store = InMemoryUsageStore(credentials)
        val service = object : UsageService {
            override suspend fun quota(credentials: Credentials): Quota =
                Quota(remaining, false, Instant.fromEpochMilliseconds(1_700_000_000_000L))

            override suspend fun debit(credentials: Credentials, seconds: Int, newDevice: Boolean): Quota {
                debitCalls++
                remaining -= seconds
                return Quota(remaining, newDevice, Instant.fromEpochMilliseconds(1_700_000_000_000L))
            }
        }
        val ledger = UsageLedger(store, service, BalanceLocks(), clock = { 1_700_000_000_000L }, newId = { "op-prepay" }, sleep = {})

        val first = ledger.prepay(credentials.identity, "task-a", "8888", 60.2, requiresReward = true, userConfirmed = true)
        val second = ledger.prepay(credentials.identity, "task-a", "8888", 60.2, requiresReward = true, userConfirmed = true)

        assertEquals(1, debitCalls)
        assertEquals(61, first?.seconds)
        assertEquals(first, second)
        assertNull(ledger.prepay(credentials.identity, "task-free", "8889", 60.0, requiresReward = false, userConfirmed = false))
    }

    @Test
    fun cancellationDuringObserveDoesNotSuspendWatch() = runTest {
        var nowNanos = 1_000_000_000L
        val store = InMemoryUsageStore(credentials, failUpdateWith = CancellationException("cancelled"))
        val service = object : UsageService {
            override suspend fun quota(credentials: Credentials): Quota =
                Quota(500, false, Instant.fromEpochMilliseconds(1_700_000_000_000L))

            override suspend fun debit(credentials: Credentials, seconds: Int, newDevice: Boolean): Quota =
                Quota(500L - seconds, newDevice, Instant.fromEpochMilliseconds(1_700_000_000_000L))
        }
        val ledger = UsageLedger(store, service, BalanceLocks(), monotonicNanos = { nowNanos })
        ledger.startWatch(credentials.identity, "7777", requiresReward = true)
        ledger.recordPlaybackState(playing = true, buffering = false)
        nowNanos += 35_000_000_000L

        assertFailsWith<CancellationException> {
            ledger.observe(playing = true, buffering = false)
        }
        assertFalse(ledger.needsRestart)
        assertTrue(ledger.debt(credentials.identity) >= 35.0)
    }

    private class InMemoryUsageStore(
        private val credentials: Credentials,
        private val failUpdateWith: Throwable? = null,
    ) : UsageStore {
        private var state = UsageState()

        override val identities: List<String> get() = listOf(credentials.identity)
        override fun usage(identity: String): UsageState? = if (identity == credentials.identity) state else null
        override fun credentials(identity: String): Credentials? = if (identity == credentials.identity) credentials else null
        override suspend fun updateUsage(identity: String, update: (UsageState) -> UsageState) {
            failUpdateWith?.let { throw it }
            if (identity != credentials.identity) throw XmlyException("missing_account", definitive = true)
            state = update(state)
        }
    }
}
