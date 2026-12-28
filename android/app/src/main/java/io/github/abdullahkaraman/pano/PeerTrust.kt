package io.github.abdullahkaraman.pano

import java.util.Locale

private val MAC_ADDRESS = Regex("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$")
private val WHITESPACE = Regex("\\s+")
private const val MAX_NAME_LENGTH = 64

/** Bluetooth adresini standart büyük harfli biçime getirir; geçersizse null döner. */
fun normalizePeerAddress(address: String?): String? {
    val clean = address?.trim()?.uppercase(Locale.ROOT) ?: return null
    return clean.takeIf { MAC_ADDRESS.matches(it) }
}

/** Cihaz adını denetim karakterlerinden temizler; boşsa null döner. */
fun normalizePeerName(name: String?): String? =
    name?.map { if (it.isISOControl() || it.category == CharCategory.FORMAT || it == '\u2028' || it == '\u2029') ' ' else it }
        ?.joinToString("")
        ?.replace(WHITESPACE, " ")
        ?.trim()
        ?.take(MAX_NAME_LENGTH)
        ?.takeIf { it.isNotEmpty() }

/** Kimlik doğrulama adrese dayanır; ad yalnız ekranda göstermek içindir. */
data class PeerIdentity(
    val address: String,
    val name: String? = null,
) {
    init {
        require(normalizePeerAddress(address) == address) { "Geçersiz Bluetooth adresi" }
    }

    companion object {
        fun from(address: String?, name: String? = null): PeerIdentity? {
            val clean = normalizePeerAddress(address) ?: return null
            return PeerIdentity(clean, normalizePeerName(name))
        }
    }
}

/** CCCD bildirim abonelik isteğinin politika kararı. */
sealed class SubscribeDecision {
    /** Eşleşmiş ve açıkça onaylanmış tek Mac; abonelik kabul edilir. */
    data class Allow(val peer: PeerIdentity) : SubscribeDecision()

    /** Eşleşmiş aday; kullanıcı onaylayana dek abonelik reddedilir. */
    data class Pending(val candidate: PeerIdentity, val stateChanged: Boolean) : SubscribeDecision()

    /** Eşleşmemiş, geçersiz, reddedilmiş ya da başka Mac onaylıyken gelen istek. */
    object Reject : SubscribeDecision()
}

/** CCCD abonelik kapatma isteğinin politika kararı. */
enum class UnsubscribeDecision {
    /** Onaylı ve eşleşmiş aktif Mac; isteği kabul et ve oturumu sıfırla. */
    ALLOW_AND_RESET,
    /** Onaylı ve eşleşmiş Mac ama aktif oturum değil; mevcut oturuma dokunma. */
    ALLOW_NOOP,
    /** Aktif oturumun eşleşmesi düşmüş; isteği reddet ve oturumu kapat. */
    REJECT_AND_RESET,
    /** Yetkisiz cihaz; isteği reddet ve aktif oturuma dokunma. */
    REJECT,
}

/** Eşleşme kaybının aktif oturum ve bekleyen aday üzerindeki etkisi. */
data class BondLossEffect(
    val dropActiveSession: Boolean,
    val pendingCleared: Boolean,
)

/**
 * Tek onaylı eş politikası: yalnız işletim sisteminde eşleşmiş (BOND_BONDED) ve kullanıcının
 * açıkça onayladığı tek Bluetooth adresi veri alışverişi yapabilir. Onaylı kayıt yalnız
 * açık "unut" işlemiyle silinir.
 */
class PeerTrust(initialApproved: PeerIdentity? = null) {

    var approved: PeerIdentity? = initialApproved
        private set

    var pending: PeerIdentity? = null
        private set

    // Bu oturumda kullanıcının reddettiği adaylar tekrar tekrar onay penceresi açmaz.
    private val rejected = mutableSetOf<String>()

    fun isApprovedAddress(address: String?): Boolean {
        val clean = normalizePeerAddress(address) ?: return false
        return approved?.address == clean
    }

    fun isTrusted(address: String?, bonded: Boolean): Boolean =
        bonded && isApprovedAddress(address)

    fun canRead(address: String?, bonded: Boolean): Boolean =
        isTrusted(address, bonded)

    fun canReceiveFrame(
        address: String?,
        bonded: Boolean,
        activeAddress: String?,
        subscribed: Boolean,
    ): Boolean {
        if (!subscribed) return false
        val clean = normalizePeerAddress(address) ?: return false
        val active = normalizePeerAddress(activeAddress) ?: return false
        return clean == active && isTrusted(clean, bonded)
    }

    fun canSendNotification(
        address: String?,
        bonded: Boolean,
        activeAddress: String?,
        subscribed: Boolean,
    ): Boolean = canReceiveFrame(address, bonded, activeAddress, subscribed)

    /**
     * Şifreli CCCD bildirim açma isteğini değerlendirir. Onaysız aday her zaman reddedilir;
     * eşleşmiş ve geçerli abonelik isteğiyse kullanıcı onayı için beklemeye alınır.
     */
    fun evaluateSubscribe(
        address: String?,
        name: String?,
        bonded: Boolean,
        validNotificationEnable: Boolean,
    ): SubscribeDecision {
        if (!validNotificationEnable || !bonded) return SubscribeDecision.Reject
        val clean = normalizePeerAddress(address) ?: return SubscribeDecision.Reject
        val cleanName = normalizePeerName(name)

        val currentApproved = approved
        if (currentApproved != null) {
            if (currentApproved.address != clean) return SubscribeDecision.Reject
            val updated = if (cleanName != null && cleanName != currentApproved.name) {
                currentApproved.copy(name = cleanName)
            } else {
                currentApproved
            }
            approved = updated
            return SubscribeDecision.Allow(updated)
        }

        if (clean in rejected) return SubscribeDecision.Reject

        val currentPending = pending
        if (currentPending == null) {
            val candidate = PeerIdentity(clean, cleanName)
            pending = candidate
            return SubscribeDecision.Pending(candidate, stateChanged = true)
        }

        if (currentPending.address == clean) {
            return if (cleanName != null && cleanName != currentPending.name) {
                val updated = currentPending.copy(name = cleanName)
                pending = updated
                SubscribeDecision.Pending(updated, stateChanged = true)
            } else {
                SubscribeDecision.Pending(currentPending, stateChanged = false)
            }
        }

        // Başka bir aday zaten onay beklerken yeni cihaz onay penceresini ele geçiremez.
        return SubscribeDecision.Reject
    }

    /** CCCD bildirim kapatma isteğini değerlendirir; yetkisiz cihaz aktif oturumu bozamaz. */
    fun evaluateUnsubscribe(
        address: String?,
        bonded: Boolean,
        activeAddress: String?,
    ): UnsubscribeDecision {
        val clean = normalizePeerAddress(address) ?: return UnsubscribeDecision.REJECT
        val active = normalizePeerAddress(activeAddress)
        val isActive = active != null && clean == active
        return when {
            isTrusted(clean, bonded) && isActive -> UnsubscribeDecision.ALLOW_AND_RESET
            isTrusted(clean, bonded) -> UnsubscribeDecision.ALLOW_NOOP
            isActive -> UnsubscribeDecision.REJECT_AND_RESET
            else -> UnsubscribeDecision.REJECT
        }
    }

    /** Kullanıcı bekleyen adayı onayladığında tek kalıcı eş olarak sabitler. */
    fun approvePending(expectedAddress: String?, bonded: Boolean): PeerIdentity? {
        if (!bonded || approved != null) return null
        val clean = normalizePeerAddress(expectedAddress) ?: return null
        val current = pending ?: return null
        if (current.address != clean) return null
        approved = current
        pending = null
        rejected.clear()
        return current
    }

    /** Kullanıcı bekleyen adayı reddeder; aynı oturumda yeniden pencere açılmaz. */
    fun rejectPending(expectedAddress: String?): Boolean {
        val clean = normalizePeerAddress(expectedAddress) ?: return false
        val current = pending ?: return false
        if (current.address != clean) return false
        pending = null
        rejected += clean
        return true
    }

    /**
     * Eşleşme kaybında aktif oturumu veya bekleyen adayı düşürür.
     * Kalıcı onay kaydı burada silinmez; yalnız açık "unut" işlemiyle kalkar.
     */
    fun onBondLost(address: String?, activeAddress: String?): BondLossEffect {
        val clean = normalizePeerAddress(address) ?: return BondLossEffect(false, false)
        val active = normalizePeerAddress(activeAddress)
        val dropActive = active != null && clean == active
        val clearPending = pending?.address == clean
        if (clearPending) pending = null
        return BondLossEffect(dropActiveSession = dropActive, pendingCleared = clearPending)
    }

    /** Kopan cihaz yalnız aktif oturumsa true döner; onay ve bekleme durumuna dokunmaz. */
    fun onDisconnect(address: String?, activeAddress: String?): Boolean {
        val clean = normalizePeerAddress(address) ?: return false
        val active = normalizePeerAddress(activeAddress) ?: return false
        return clean == active
    }

    /** Bluetooth kapanışı gibi geçici sıfırlamalarda bekleyen/reddedilen adayları temizler. */
    fun clearTransient() {
        pending = null
        rejected.clear()
    }

    /** Kullanıcının onaylı "unut" eylemi: kalıcı eş ve geçici durum tamamen temizlenir. */
    fun forget() {
        approved = null
        pending = null
        rejected.clear()
    }
}
