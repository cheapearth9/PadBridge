import SwiftUI
import Network

struct ContentView: View {
    @StateObject private var client = PadClient()
    @State private var pinText = ""
    @State private var manualHost = ""

    private var pin: UInt16 { UInt16(pinText) ?? 0 }

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(spacing: 16) {
                    statusCard
                    connectCard
                    #if PB_JAILBREAK
                    JBSection(client: client)
                    #endif
                    PadPreview(state: client.state)
                        .frame(height: 220)
                        .padding(12)
                        .background(Color(.secondarySystemBackground))
                        .cornerRadius(16)
                }
                .padding()
            }
            .navigationTitle("Pad Bridge")
        }
        .navigationViewStyle(.stack)
        .preferredColorScheme(.dark)
        .onAppear { client.startBrowsing() }
    }

    private var statusCard: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Circle().fill(client.live ? Color.green : Color.gray).frame(width: 12, height: 12)
                Text(client.status).font(.headline)
            }
            Text("\(client.packetsPerSecond) packets/s")
                .font(.footnote).foregroundColor(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding()
        .background(Color(.secondarySystemBackground))
        .cornerRadius(16)
    }

    private var connectCard: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Android host").font(.headline)
            TextField("PIN shown on the phone", text: $pinText)
                .keyboardType(.numberPad)
                .textFieldStyle(.roundedBorder)

            if client.hosts.isEmpty {
                Text("Searching the network for a Pad Bridge host...")
                    .font(.footnote).foregroundColor(.secondary)
            }
            ForEach(client.hosts, id: \.endpoint) { result in
                Button(hostName(result.endpoint)) {
                    client.connect(to: result.endpoint, pin: pin)
                }
                .buttonStyle(.borderedProminent)
            }

            Text("Or enter its IP address").font(.footnote).foregroundColor(.secondary)
            HStack {
                TextField("192.168.1.20", text: $manualHost)
                    .keyboardType(.numbersAndPunctuation)
                    .autocapitalization(.none)
                    .textFieldStyle(.roundedBorder)
                Button("Connect") { client.connect(host: manualHost, pin: pin) }
                    .buttonStyle(.bordered)
                    .disabled(manualHost.isEmpty)
            }
            Button("Disconnect") { client.disconnect() }
                .buttonStyle(.bordered)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding()
        .background(Color(.secondarySystemBackground))
        .cornerRadius(16)
    }

    private func hostName(_ e: NWEndpoint) -> String {
        if case let .service(name, _, _, _) = e { return name }
        return "\(e)"
    }
}

/// Live drawing of the controller state.
struct PadPreview: View {
    let state: PadState

    private static func dot(_ ctx: inout GraphicsContext, _ x: CGFloat, _ y: CGFloat, _ r: CGFloat,
                            _ on: Bool, _ label: String? = nil) {
        let rect = CGRect(x: x - r, y: y - r, width: 2 * r, height: 2 * r)
        ctx.fill(Path(ellipseIn: rect), with: .color(on ? .blue : Color(white: 0.25)))
        if let l = label {
            ctx.draw(Text(l).font(.system(size: r)).foregroundColor(.white), at: CGPoint(x: x, y: y))
        }
    }

    private static func bar(_ ctx: inout GraphicsContext, _ rect: CGRect, _ frac: CGFloat) {
        ctx.fill(Path(roundedRect: rect, cornerRadius: rect.height / 2), with: .color(Color(white: 0.25)))
        if frac > 0.02 {
            let f = CGRect(x: rect.minX, y: rect.minY, width: rect.width * min(frac, 1), height: rect.height)
            ctx.fill(Path(roundedRect: f, cornerRadius: rect.height / 2), with: .color(.blue))
        }
    }

    private static func stick(_ ctx: inout GraphicsContext, _ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat,
                              _ x: Int16, _ y: Int16, _ down: Bool) {
        let rect = CGRect(x: cx - r, y: cy - r, width: 2 * r, height: 2 * r)
        ctx.stroke(Path(ellipseIn: rect), with: .color(Color(white: 0.25)), lineWidth: 3)
        let kx = cx + CGFloat(x) / 32767 * r * 0.6
        let ky = cy + CGFloat(y) / 32767 * r * 0.6
        dot(&ctx, kx, ky, r * 0.42, down)
    }

    var body: some View {
        Canvas { ctx, size in
            let w = size.width
            let h = size.height
            let bh = h * 0.07

            PadPreview.bar(&ctx, CGRect(x: w * 0.05, y: h * 0.04, width: w * 0.25, height: bh), CGFloat(state.lt) / 255)
            PadPreview.bar(&ctx, CGRect(x: w * 0.05, y: h * 0.14, width: w * 0.25, height: bh), state.pressed(4) ? 1 : 0)
            PadPreview.bar(&ctx, CGRect(x: w * 0.70, y: h * 0.04, width: w * 0.25, height: bh), CGFloat(state.rt) / 255)
            PadPreview.bar(&ctx, CGRect(x: w * 0.70, y: h * 0.14, width: w * 0.25, height: bh), state.pressed(5) ? 1 : 0)

            PadPreview.stick(&ctx, w * 0.20, h * 0.48, h * 0.17, state.lx, state.ly, state.pressed(10))
            PadPreview.stick(&ctx, w * 0.63, h * 0.76, h * 0.15, state.rx, state.ry, state.pressed(11))

            // d-pad
            let dx = w * 0.37, dy = h * 0.76, a = h * 0.06
            PadPreview.dot(&ctx, dx, dy - a * 1.6, a, state.dirY == -1)
            PadPreview.dot(&ctx, dx, dy + a * 1.6, a, state.dirY == 1)
            PadPreview.dot(&ctx, dx - a * 1.6, dy, a, state.dirX == -1)
            PadPreview.dot(&ctx, dx + a * 1.6, dy, a, state.dirX == 1)

            // centre
            PadPreview.dot(&ctx, w * 0.42, h * 0.45, h * 0.04, state.pressed(8))
            PadPreview.dot(&ctx, w * 0.50, h * 0.36, h * 0.05, state.pressed(12))
            PadPreview.dot(&ctx, w * 0.58, h * 0.45, h * 0.04, state.pressed(9))

            // face buttons
            let fx = w * 0.80, fy = h * 0.46, d = h * 0.13, r = h * 0.075
            PadPreview.dot(&ctx, fx, fy + d, r, state.pressed(0), "A")
            PadPreview.dot(&ctx, fx + d, fy, r, state.pressed(1), "B")
            PadPreview.dot(&ctx, fx - d, fy, r, state.pressed(2), "X")
            PadPreview.dot(&ctx, fx, fy - d, r, state.pressed(3), "Y")
        }
    }
}
