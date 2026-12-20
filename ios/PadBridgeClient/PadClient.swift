import Foundation
import Network

/// Finds the Android host, sends HELLO keepalives and publishes the latest controller state.
final class PadClient: ObservableObject {
    @Published var hosts: [NWBrowser.Result] = []
    @Published var status = "Not connected"
    @Published var state = PadState()
    @Published var packetsPerSecond = 0
    @Published var live = false
    /// Called on the main queue with every newer state (used by the jailbreak build).
    var onState: ((PadState) -> Void)?

    private var browser: NWBrowser?
    private var conn: NWConnection?
    private var helloTimer: Timer?
    private var rateTimer: Timer?
    private var lastSeq: UInt16?
    private var count = 0
    private var lastPacket = Date.distantPast
    private var pin: UInt16 = 0

    func startBrowsing() {
        guard browser == nil else { return }
        let b = NWBrowser(for: .bonjour(type: "_padbridge._udp", domain: nil), using: .udp)
        b.browseResultsChangedHandler = { [weak self] results, _ in
            DispatchQueue.main.async { self?.hosts = Array(results) }
        }
        b.stateUpdateHandler = { [weak self] st in
            if case .failed(let e) = st {
                DispatchQueue.main.async { self?.status = "Search failed: \(e)" }
            }
        }
        b.start(queue: .main)
        browser = b
    }

    func connect(host: String, pin: UInt16) {
        guard let port = NWEndpoint.Port(rawValue: PBC.port) else { return }
        connect(to: .hostPort(host: NWEndpoint.Host(host), port: port), pin: pin)
    }

    func connect(to endpoint: NWEndpoint, pin: UInt16) {
        disconnect(sendBye: false)
        self.pin = pin
        let c = NWConnection(to: endpoint, using: .udp)
        conn = c
        c.stateUpdateHandler = { [weak self] st in
            DispatchQueue.main.async {
                switch st {
                case .ready: self?.status = "Connected, waiting for data..."
                case .failed(let e): self?.status = "Failed: \(e)"
                case .waiting(let e): self?.status = "Waiting: \(e)"
                default: break
                }
            }
        }
        c.start(queue: .main)
        receive(c)
        sendHello()
        helloTimer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            self?.sendHello()
            self?.checkLive()
        }
        rateTimer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            guard let self = self else { return }
            self.packetsPerSecond = self.count
            self.count = 0
        }
    }

    func disconnect(sendBye: Bool = true) {
        helloTimer?.invalidate()
        rateTimer?.invalidate()
        helloTimer = nil
        rateTimer = nil
        if let c = conn {
            if sendBye {
                c.send(content: PBC.byePacket(), completion: .contentProcessed { _ in c.cancel() })
            } else {
                c.cancel()
            }
        }
        conn = nil
        lastSeq = nil
        live = false
        packetsPerSecond = 0
        count = 0
        state = PadState()
        status = "Not connected"
    }

    private func sendHello() {
        conn?.send(content: PBC.helloPacket(pin: pin), completion: .contentProcessed { _ in })
    }

    private func checkLive() {
        if live && Date().timeIntervalSince(lastPacket) > 3 {
            live = false
            status = "No data from host"
        }
    }

    private func receive(_ c: NWConnection) {
        c.receiveMessage { [weak self] data, _, _, error in
            guard let self = self, self.conn === c else { return }
            if let data = data, let parsed = PadState.parse(data) {
                self.lastPacket = Date()
                let isNewer: Bool
                if let last = self.lastSeq {
                    isNewer = Int16(bitPattern: parsed.seq &- last) > 0
                } else {
                    isNewer = true
                }
                if isNewer {
                    self.lastSeq = parsed.seq
                    self.state = parsed.state
                    self.onState?(parsed.state)
                    self.count += 1
                }
                if !self.live {
                    self.live = true
                    self.status = "Receiving"
                }
            }
            if error == nil { self.receive(c) }
        }
    }
}
