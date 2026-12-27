import AppKit

/// Herhangi bir uygulamada dosya sürüklenince ekranın üst ortasında beliren bırakma kutusu.
final class DropZone {
    private let canSend: () -> Bool
    private let panel: NSPanel
    private let drag = NSPasteboard(name: .drag)
    private var seen: Int
    private var monitors: [Any?] = []

    init(canSend: @escaping () -> Bool, onDrop: @escaping ([URL]) -> Void) {
        self.canSend = canSend
        seen = drag.changeCount
        let view = DropView(frame: NSRect(x: 0, y: 0, width: 260, height: 84))
        panel = NSPanel(contentRect: view.frame, styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: true)
        panel.contentView = view
        panel.level = .popUpMenu
        panel.isOpaque = false
        panel.backgroundColor = .clear
        panel.hidesOnDeactivate = false
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
        view.onDrop = onDrop
        monitors = [
            NSEvent.addGlobalMonitorForEvents(matching: .leftMouseDragged) { [weak self] _ in self?.dragged() },
            NSEvent.addGlobalMonitorForEvents(matching: .leftMouseUp) { [weak self] _ in self?.released() },
        ]
    }

    deinit { monitors.compactMap { $0 }.forEach(NSEvent.removeMonitor) }

    /// Sürükleme panosu eski içeriği saklar; yeni bir sürükleme yalnız sayacın değişmesinden anlaşılır.
    private func dragged() {
        guard drag.changeCount != seen else { return }
        seen = drag.changeCount
        guard drag.types?.contains(.fileURL) == true, canSend() else { return }
        let mouse = NSEvent.mouseLocation
        guard let area = (NSScreen.screens.first { NSMouseInRect(mouse, $0.frame, false) } ?? .main)?.visibleFrame else { return }
        panel.setFrameOrigin(NSPoint(x: area.midX - panel.frame.width / 2, y: area.maxY - panel.frame.height - 12))
        panel.orderFrontRegardless()
    }

    private func released() {
        seen = drag.changeCount
        // Bırakma olayı fareden sonra gelir; pencere hemen kapanırsa dosya kaybolur.
        let shown = seen
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { [weak self] in
            guard let self, self.seen == shown else { return } // yeni sürükleme başladı
            self.panel.orderOut(nil)
        }
    }
}

private final class DropView: NSVisualEffectView {
    var onDrop: (([URL]) -> Void)?

    override init(frame: NSRect) {
        super.init(frame: frame)
        material = .hudWindow
        state = .active
        wantsLayer = true
        layer?.cornerRadius = 18
        layer?.masksToBounds = true
        layer?.borderWidth = 2
        highlight(false)
        let icon = NSImageView(image: makeStatusIcon(connected: true))
        let label = NSTextField(labelWithString: NSLocalizedString("drop.send", comment: ""))
        label.font = .systemFont(ofSize: 15, weight: .medium)
        let stack = NSStackView(views: [icon, label])
        stack.translatesAutoresizingMaskIntoConstraints = false
        addSubview(stack)
        NSLayoutConstraint.activate([
            stack.centerXAnchor.constraint(equalTo: centerXAnchor),
            stack.centerYAnchor.constraint(equalTo: centerYAnchor),
        ])
        registerForDraggedTypes([.fileURL])
    }

    required init?(coder: NSCoder) { fatalError() }

    private func highlight(_ on: Bool) {
        layer?.borderColor = (on ? NSColor.controlAccentColor : NSColor.separatorColor).cgColor
    }

    override func draggingEntered(_ sender: NSDraggingInfo) -> NSDragOperation {
        highlight(true)
        return .copy
    }

    override func draggingExited(_ sender: NSDraggingInfo?) { highlight(false) }

    override func performDragOperation(_ sender: NSDraggingInfo) -> Bool {
        highlight(false)
        let files = droppedFiles(sender)
        onDrop?(files)
        return !files.isEmpty
    }
}

func droppedFiles(_ info: NSDraggingInfo) -> [URL] {
    info.draggingPasteboard.readObjects(forClasses: [NSURL.self], options: [.urlReadingFileURLsOnly: true]) as? [URL] ?? []
}
