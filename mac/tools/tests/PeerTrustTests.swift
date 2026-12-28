import Foundation

/// main.swift'teki `check` ile çalışır; her `PeerTrust(defaults:)` bir yeniden başlatmayı temsil eder.
func testPeerTrust() {
    let suite = "pano-peer-trust-\(UUID().uuidString)"
    let defaults = UserDefaults(suiteName: suite)!
    defer { defaults.removePersistentDomain(forName: suite) }
    let mine = UUID()
    let other = UUID()
    check(PeerCandidate(id: mine, name: nil) == PeerCandidate(id: mine, name: nil), false, "trust: separate pairing requests")

    // İlk açılış
    var trust = PeerTrust(defaults: defaults)
    check(trust.isPinned, false, "trust: starts unpinned")
    check(trust.reconnectID, nil, "trust: nothing to reconnect")
    check(trust.mayConnect(mine), true, "trust: new phone may connect")
    check(trust.isApproved(mine), false, "trust: new phone is not approved")

    // Eski sürümün kaydı yalnız ipucudur
    defaults.set(mine.uuidString, forKey: "phoneID")
    trust = PeerTrust(defaults: defaults)
    check(trust.reconnectID, mine, "trust: legacy id is a reconnect hint")
    check(trust.isPinned, false, "trust: legacy id is not a pin")
    check(trust.isApproved(mine), false, "trust: legacy id is not approved")
    check(trust.mayConnect(other), true, "trust: legacy id does not block others")

    // Ret yalnız oturum boyunca geçerlidir
    trust.decline(mine)
    check(trust.mayConnect(mine), false, "trust: declined phone is ignored")
    check(trust.reconnectID, nil, "trust: declined hint is not retried")
    check(trust.approve(mine), false, "trust: declined phone cannot be approved")
    check(trust.isPinned, false, "trust: refused approval stores nothing")
    check(trust.mayConnect(other), true, "trust: declining one keeps others")
    trust = PeerTrust(defaults: defaults)
    check(trust.mayConnect(mine), true, "trust: decline ends with the session")

    // Onay tektir, ipucundan önce gelir ve kalıcıdır
    check(trust.approve(other), true, "trust: approves")
    for (label, state) in [("same session", trust), ("after restart", PeerTrust(defaults: defaults))] {
        check(state.isApproved(other), true, "trust: approved, \(label)")
        check(state.reconnectID, other, "trust: pin beats hint, \(label)")
        check(state.mayConnect(mine), false, "trust: others blocked, \(label)")
        check(state.isApproved(mine), false, "trust: others not approved, \(label)")
        check(state.approve(mine), false, "trust: pin is not replaced, \(label)")
        check(state.pinned, other, "trust: pin unchanged, \(label)")
    }

    // Unutma
    trust.forget()
    trust = PeerTrust(defaults: defaults)
    check(trust.isPinned, false, "trust: forget clears the pin")
    check(trust.isApproved(other), false, "trust: forgotten phone is not approved")
    check(trust.reconnectID, nil, "trust: forget clears the hint")
    check(trust.approve(mine), true, "trust: another phone can be approved after forget")

    // Bozuk onay kapalı kalır
    defaults.set("not-a-uuid", forKey: "approvedPhoneID")
    defaults.set(mine.uuidString, forKey: "phoneID")
    trust = PeerTrust(defaults: defaults)
    check(trust.isPinned, true, "trust: corrupt pin can be forgotten")
    check(trust.mayConnect(mine), false, "trust: corrupt pin blocks connections")
    check(trust.reconnectID, nil, "trust: corrupt pin ignores the hint")
    check(trust.approve(mine), false, "trust: corrupt pin is not replaced")

    // Penceredeki ad
    check(peerDisplayName("Pixel 8"), "Pixel 8", "peer name: plain")
    check(peerDisplayName(" Ayşe'nin\n\u{2028}\u{202E}telefonu "), "Ayşe'nintelefonu", "peer name: no line or direction tricks")
    check(peerDisplayName(String(repeating: "a", count: 300)), String(repeating: "a", count: 64), "peer name: limited")
    check(peerDisplayName(nil), nil, "peer name: missing")
    check(peerDisplayName(" \n"), nil, "peer name: blank")
}
