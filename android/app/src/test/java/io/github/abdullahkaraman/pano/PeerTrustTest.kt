package io.github.abdullahkaraman.pano

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerTrustTest {

    private val macA = "AA:BB:CC:DD:EE:01"
    private val macB = "AA:BB:CC:DD:EE:02"

    @Test
    fun normalizesValidAddressesAndRejectsInvalidOnes() {
        assertEquals(macA, normalizePeerAddress(" aa:bb:cc:dd:ee:01 "))
        assertNull(normalizePeerAddress(null))
        assertNull(normalizePeerAddress(""))
        assertNull(normalizePeerAddress("not-a-mac"))
        assertNull(normalizePeerAddress("AA:BB:CC:DD:EE:GG"))
        assertNull(normalizePeerAddress("AA:BB:CC:DD:EE:01:02"))
    }

    @Test
    fun sanitizesPeerNames() {
        assertEquals("Mac Pro", normalizePeerName("Mac\u202E\u2028Pro"))
        assertEquals("MacBook Pro", normalizePeerName("  MacBook\n\tPro  "))
        assertNull(normalizePeerName("   \n\t  "))
        assertNull(normalizePeerName(null))
        assertEquals(64, normalizePeerName("a".repeat(100))?.length)
        assertNull(PeerIdentity.from("invalid", "Mac"))
    }

    @Test
    fun rejectsUnbondedOrInvalidSubscribeWithoutCreatingPending() {
        val trust = PeerTrust()

        assertEquals(
            SubscribeDecision.Reject,
            trust.evaluateSubscribe(macA, "Mac", bonded = false, validNotificationEnable = true),
        )
        assertNull(trust.pending)

        assertEquals(
            SubscribeDecision.Reject,
            trust.evaluateSubscribe(macA, "Mac", bonded = true, validNotificationEnable = false),
        )
        assertNull(trust.pending)

        assertEquals(
            SubscribeDecision.Reject,
            trust.evaluateSubscribe("bad", "Mac", bonded = true, validNotificationEnable = true),
        )
        assertNull(trust.pending)
    }

    @Test
    fun bondedCandidateIsRejectedUntilApprovedAndRetriesDoNotRepeatStateChange() {
        val trust = PeerTrust()

        val first = trust.evaluateSubscribe(macA.lowercase(), "MacBook", bonded = true, validNotificationEnable = true)
        assertEquals(
            SubscribeDecision.Pending(PeerIdentity(macA, "MacBook"), stateChanged = true),
            first,
        )
        assertNull(trust.approved)
        assertFalse(trust.isTrusted(macA, bonded = true))
        assertFalse(trust.canRead(macA, bonded = true))
        assertFalse(trust.canReceiveFrame(macA, bonded = true, activeAddress = macA, subscribed = true))
        assertFalse(trust.canSendNotification(macA, bonded = true, activeAddress = macA, subscribed = true))

        // Aynı adayın tekrar denemesi yeni onay penceresi tetiklemez.
        val retry = trust.evaluateSubscribe(macA, "MacBook", bonded = true, validNotificationEnable = true)
        assertEquals(
            SubscribeDecision.Pending(PeerIdentity(macA, "MacBook"), stateChanged = false),
            retry,
        )

        // Farklı bir eşleşmiş aday bekleyen adayın yerini alamaz.
        assertEquals(
            SubscribeDecision.Reject,
            trust.evaluateSubscribe(macB, "Other Mac", bonded = true, validNotificationEnable = true),
        )
        assertEquals(PeerIdentity(macA, "MacBook"), trust.pending)
    }

    @Test
    fun pendingCandidateNameUpdateIsReflected() {
        val trust = PeerTrust()
        trust.evaluateSubscribe(macA, null, bonded = true, validNotificationEnable = true)

        val updated = trust.evaluateSubscribe(macA, "Mac Studio", bonded = true, validNotificationEnable = true)
        assertEquals(
            SubscribeDecision.Pending(PeerIdentity(macA, "Mac Studio"), stateChanged = true),
            updated,
        )
    }

    @Test
    fun approveRequiresMatchingPendingAndBondThenAllowsReconnect() {
        val trust = PeerTrust()
        trust.evaluateSubscribe(macA, "MacBook", bonded = true, validNotificationEnable = true)

        assertNull(trust.approvePending(macB, bonded = true))
        assertNull(trust.approvePending(macA, bonded = false))
        assertNull(trust.approved)

        val approved = trust.approvePending(macA, bonded = true)
        assertEquals(PeerIdentity(macA, "MacBook"), approved)
        assertEquals(approved, trust.approved)
        assertNull(trust.pending)

        // Onaydan sonra Mac yeniden denediğinde abonelik kabul edilir.
        val reconnect = trust.evaluateSubscribe(macA, "MacBook", bonded = true, validNotificationEnable = true)
        assertEquals(SubscribeDecision.Allow(PeerIdentity(macA, "MacBook")), reconnect)
        assertTrue(trust.canRead(macA, bonded = true))
        assertTrue(trust.canReceiveFrame(macA, bonded = true, activeAddress = macA, subscribed = true))
        assertTrue(trust.canSendNotification(macA, bonded = true, activeAddress = macA, subscribed = true))

        // Abone değilken (uyku zaman aşımı gibi) çerçeve ve bildirim kapalıdır.
        assertFalse(trust.canReceiveFrame(macA, bonded = true, activeAddress = macA, subscribed = false))
        assertFalse(trust.canSendNotification(macA, bonded = true, activeAddress = macA, subscribed = false))
    }

    @Test
    fun persistedPinSurvivesRestartAndBlocksOtherBondedDevices() {
        val trust = PeerTrust(PeerIdentity(macA, "My Mac"))

        // Başka bir eşleşmiş cihaz onaylı oturumu devralamaz veya bekleyen aday oluşturamaz.
        assertEquals(
            SubscribeDecision.Reject,
            trust.evaluateSubscribe(macB, "Attacker Mac", bonded = true, validNotificationEnable = true),
        )
        assertNull(trust.pending)
        assertFalse(trust.canRead(macB, bonded = true))
        assertFalse(trust.canReceiveFrame(macB, bonded = true, activeAddress = macA, subscribed = true))
        assertFalse(trust.canSendNotification(macB, bonded = true, activeAddress = macA, subscribed = true))
        assertEquals(
            UnsubscribeDecision.REJECT,
            trust.evaluateUnsubscribe(macB, bonded = true, activeAddress = macA),
        )
        assertFalse(trust.onDisconnect(macB, activeAddress = macA))

        // Onaylı Mac doğrudan yeniden bağlanabilir.
        assertEquals(
            SubscribeDecision.Allow(PeerIdentity(macA, "My Mac")),
            trust.evaluateSubscribe(macA, "My Mac", bonded = true, validNotificationEnable = true),
        )
        assertTrue(trust.onDisconnect(macA, activeAddress = macA))
        assertEquals(PeerIdentity(macA, "My Mac"), trust.approved)
    }

    @Test
    fun rejectedCandidateIsSuppressedForSessionWhileAnotherCandidateCanAsk() {
        val trust = PeerTrust()
        trust.evaluateSubscribe(macA, "Wrong Mac", bonded = true, validNotificationEnable = true)

        assertFalse(trust.rejectPending(macB))
        assertTrue(trust.rejectPending(macA))
        assertNull(trust.pending)

        // Reddedilen aday tekrar denese de yeni onay istemez.
        assertEquals(
            SubscribeDecision.Reject,
            trust.evaluateSubscribe(macA, "Wrong Mac", bonded = true, validNotificationEnable = true),
        )
        assertNull(trust.pending)

        // Başka bir eşleşmiş aday onay isteyebilir.
        val other = trust.evaluateSubscribe(macB, "Real Mac", bonded = true, validNotificationEnable = true)
        assertEquals(
            SubscribeDecision.Pending(PeerIdentity(macB, "Real Mac"), stateChanged = true),
            other,
        )
    }

    @Test
    fun bondLossDropsActiveSessionAndClearsPendingWithoutClearingPin() {
        val trust = PeerTrust(PeerIdentity(macA, "My Mac"))

        // İlgisiz cihazın eşleşme kaybı oturumu etkilemez.
        assertEquals(
            BondLossEffect(dropActiveSession = false, pendingCleared = false),
            trust.onBondLost(macB, activeAddress = macA),
        )

        // Onaylı cihaz eşleşmeyi kaybedince oturum düşer ama kalıcı kayıt korunur.
        assertEquals(
            BondLossEffect(dropActiveSession = true, pendingCleared = false),
            trust.onBondLost(macA, activeAddress = macA),
        )
        assertEquals(PeerIdentity(macA, "My Mac"), trust.approved)
        assertFalse(trust.isTrusted(macA, bonded = false))
        assertEquals(
            SubscribeDecision.Reject,
            trust.evaluateSubscribe(macA, "My Mac", bonded = false, validNotificationEnable = true),
        )
        assertEquals(
            UnsubscribeDecision.REJECT_AND_RESET,
            trust.evaluateUnsubscribe(macA, bonded = false, activeAddress = macA),
        )

        // Bekleyen aday eşleşmeyi kaybedince bekleme listesi temizlenir.
        val pendingTrust = PeerTrust()
        pendingTrust.evaluateSubscribe(macB, "Candidate", bonded = true, validNotificationEnable = true)
        assertEquals(
            BondLossEffect(dropActiveSession = false, pendingCleared = true),
            pendingTrust.onBondLost(macB, activeAddress = null),
        )
        assertNull(pendingTrust.pending)
    }

    @Test
    fun unsubscribeDecisionsCoverAllStates() {
        val trust = PeerTrust(PeerIdentity(macA, "My Mac"))

        assertEquals(
            UnsubscribeDecision.ALLOW_AND_RESET,
            trust.evaluateUnsubscribe(macA, bonded = true, activeAddress = macA),
        )
        assertEquals(
            UnsubscribeDecision.ALLOW_NOOP,
            trust.evaluateUnsubscribe(macA, bonded = true, activeAddress = null),
        )
        assertEquals(
            UnsubscribeDecision.REJECT_AND_RESET,
            trust.evaluateUnsubscribe(macA, bonded = false, activeAddress = macA),
        )
        assertEquals(
            UnsubscribeDecision.REJECT,
            trust.evaluateUnsubscribe(macB, bonded = true, activeAddress = macA),
        )
    }

    @Test
    fun clearTransientPreservesPinWhileForgetClearsEverything() {
        val trust = PeerTrust(PeerIdentity(macA, "My Mac"))
        trust.clearTransient()
        assertEquals(PeerIdentity(macA, "My Mac"), trust.approved)

        trust.forget()
        assertNull(trust.approved)
        assertNull(trust.pending)
        assertFalse(trust.isTrusted(macA, bonded = true))

        // Unutulduktan sonra aynı cihaz bile yeniden onay gerektirir.
        val again = trust.evaluateSubscribe(macA, "My Mac", bonded = true, validNotificationEnable = true)
        assertEquals(
            SubscribeDecision.Pending(PeerIdentity(macA, "My Mac"), stateChanged = true),
            again,
        )
    }
}
