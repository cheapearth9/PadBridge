#if PB_JAILBREAK
import Foundation
import SwiftUI

/// Creates a system-wide virtual HID gamepad through the private IOHIDUserDevice API.
/// Only works when the app is installed with the entitlements in JB/entitlements.plist
/// (jailbreak, or TrollStore). Symbols are looked up at runtime, so the app still launches without them.
final class VirtualHID {
    static let shared = VirtualHID()

    private typealias CreateFn = @convention(c) (UnsafeRawPointer?, UnsafeRawPointer) -> UnsafeMutableRawPointer?
    private typealias ReportFn = @convention(c) (UnsafeRawPointer, UnsafePointer<UInt8>, CFIndex) -> Int32

    private var device: UnsafeMutableRawPointer?
    private var report: ReportFn?

    var isRunning: Bool { device != nil }

    /// Returns "ok" or a message describing what failed.
    func start() -> String {
        if device != nil { return "ok" }
        guard let lib = dlopen("/System/Library/Frameworks/IOKit.framework/IOKit", RTLD_NOW) else {
            return "Could not load IOKit"
        }
        guard let r = dlsym(lib, "IOHIDUserDeviceHandleReport") else {
            return "IOHIDUserDeviceHandleReport not found on this iOS version"
        }
        let withProps = dlsym(lib, "IOHIDUserDeviceCreateWithProperties")
        let plain = dlsym(lib, "IOHIDUserDeviceCreate")
        if withProps == nil && plain == nil { return "No IOHIDUserDevice create function found" }
        typealias CreateWithPropsFn = @convention(c) (UnsafeRawPointer?, UnsafeRawPointer, UInt64) -> UnsafeMutableRawPointer?
        let create: (UnsafeRawPointer?, UnsafeRawPointer) -> UnsafeMutableRawPointer? = { alloc, dict in
            if let w = withProps, let d = unsafeBitCast(w, to: CreateWithPropsFn.self)(alloc, dict, 0) { return d }
            if let c = plain { return unsafeBitCast(c, to: CreateFn.self)(alloc, dict) }
            return nil
        }
        report = unsafeBitCast(r, to: ReportFn.self)

        let variants: [[String: Any]] = [
            [
                "ReportDescriptor": Data(xboxReportDescriptor),
                "VendorID": 0x045E, "ProductID": 0x02FD,
                "Product": "Xbox Wireless Controller", "Manufacturer": "Microsoft",
                "Transport": "Bluetooth", "VirtualDevice": true,
            ],
            [
                "ReportDescriptor": Data(xboxReportDescriptor),
                "VendorID": 0x045E, "ProductID": 0x02FD,
                "Product": "Xbox Wireless Controller",
            ],
            [
                "ReportDescriptor": Data(xboxReportDescriptor),
            ],
        ]
        var created: UnsafeMutableRawPointer?
        var tried = 0
        for v in variants {
            tried += 1
            // Retained on purpose (a few bytes leaked): the dictionary must stay alive for the whole call and as long as the device.
            let dict = Unmanaged.passRetained(v as CFDictionary)
            if let d = create(nil, UnsafeRawPointer(dict.toOpaque())) { created = d; break }
            dict.release()
        }
        guard let dev = created else {
            return "Creating the virtual device failed after \(tried) attempts. iOS \(ProcessInfo.processInfo.operatingSystemVersionString). Entitlement hid.virtual.device: \(Self.entitlementState()). Sandbox-exempt entitlement: \(Self.entitlementState("com.apple.private.security.no-sandbox")). Kernel open: \(Self.kernelProbe()). Functions: \(withProps != nil ? "WithProperties " : "")\(plain != nil ? "Create" : "")."
        }
        device = dev
        return "ok"
    }

    /// Asks the OS whether this process actually holds the HID virtual-device entitlement.
    static func entitlementState(_ key: String = "com.apple.developer.hid.virtual.device") -> String {
        guard let sec = dlopen("/System/Library/Frameworks/Security.framework/Security", RTLD_NOW),
              let f1 = dlsym(sec, "SecTaskCreateFromSelf"),
              let f2 = dlsym(sec, "SecTaskCopyValueForEntitlement") else { return "unknown (Security symbols missing)" }
        typealias F1 = @convention(c) (CFAllocator?) -> CFTypeRef?
        typealias F2 = @convention(c) (CFTypeRef, CFString, UnsafeMutablePointer<Unmanaged<CFError>?>?) -> CFTypeRef?
        guard let task = unsafeBitCast(f1, to: F1.self)(nil) else { return "unknown (no task)" }
        let v = unsafeBitCast(f2, to: F2.self)(task, key as CFString, nil)
        return v == nil ? "MISSING (TrollStore did not apply it)" : "present"
    }

    /// Opens the kernel HID resource service directly so the raw kern_return code shows why creation fails.
    static func kernelProbe() -> String {
        guard let io = dlopen("/System/Library/Frameworks/IOKit.framework/IOKit", RTLD_NOW),
              let m = dlsym(io, "IOServiceMatching"),
              let g = dlsym(io, "IOServiceGetMatchingService"),
              let o = dlsym(io, "IOServiceOpen"),
              let cl = dlsym(io, "IOServiceClose") else { return "symbols missing" }
        typealias M = @convention(c) (UnsafePointer<CChar>) -> Unmanaged<CFMutableDictionary>?
        typealias G = @convention(c) (UInt32, Unmanaged<CFMutableDictionary>?) -> UInt32
        typealias O = @convention(c) (UInt32, UInt32, UInt32, UnsafeMutablePointer<UInt32>) -> Int32
        typealias C = @convention(c) (UInt32) -> Int32
        let match = unsafeBitCast(m, to: M.self), get = unsafeBitCast(g, to: G.self)
        let open = unsafeBitCast(o, to: O.self), close = unsafeBitCast(cl, to: C.self)
        let svc = get(0, match("IOHIDResource"))
        if svc == 0 { return "IOHIDResource service not found" }
        var out: [String] = []
        for t in UInt32(0)...2 {
            var conn: UInt32 = 0
            let r = open(svc, mach_task_self_, t, &conn)
            out.append("type\(t)=0x" + String(UInt32(bitPattern: r), radix: 16))
            if r == 0 { _ = close(conn) }
        }
        return out.joined(separator: " ")
    }

    func stop() {
        // The IOHIDUserDevice is intentionally leaked on stop (no CFRelease in Swift); it is tiny.
        device = nil
    }

    func send(_ bytes: [UInt8]) {
        guard let d = device, let fn = report else { return }
        bytes.withUnsafeBufferPointer { p in
            if let base = p.baseAddress {
                _ = fn(UnsafeRawPointer(d), base, bytes.count)
            }
        }
    }
}

enum HIDReports {
    // canonical button bit -> Xbox One S button bit
    private static let xboxButtons: [(Int, Int)] = [
        (0, 0), (1, 1), (2, 3), (3, 4), (4, 6), (5, 7), (8, 10), (9, 11), (12, 12), (10, 13), (11, 14),
    ]

    /// Xbox One S Bluetooth layout, 16 bytes behind report ID 1.
    static func xbox(_ s: PadState) -> [UInt8] {
        var out = [UInt8](repeating: 0, count: 17)
        out[0] = 1
        func put16(_ off: Int, _ v: Int) {
            let c = max(0, min(65535, v))
            out[1 + off] = UInt8(c & 0xFF)
            out[2 + off] = UInt8((c >> 8) & 0xFF)
        }
        func axis(_ v: Int16) -> Int { Int((Double(v) / 32767.0 + 1.0) * 32767.5) }
        put16(0, axis(s.lx))
        put16(2, axis(s.ly))
        put16(4, axis(s.rx))
        put16(6, axis(s.ry))
        put16(8, Int(Double(s.lt) / 255.0 * 1023.0))
        put16(10, Int(Double(s.rt) / 255.0 * 1023.0))
        out[1 + 12] = s.hat >= 8 ? 0 : s.hat + 1
        var b = 0
        for (from, to) in xboxButtons where s.pressed(from) { b |= 1 << to }
        put16(13, b)
        return out
    }
}

struct JBSection: View {
    @ObservedObject var client: PadClient
    @State private var enabled = false
    @State private var result = "Off"
    @State private var failed = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("System-wide controller").font(.headline)
            Text("Jailbreak / TrollStore build. Creates a virtual Xbox controller that every app can see.")
                .font(.footnote).foregroundColor(.secondary)
            Toggle("Virtual controller", isOn: $enabled)
                .onChange(of: enabled) { on in
                    if failed { failed = false; return } // revert after a failed start: keep the error text
                    if on {
                        let r = VirtualHID.shared.start()
                        if r == "ok" {
                            result = "ok"
                            client.onState = { VirtualHID.shared.send(HIDReports.xbox($0)) }
                        } else {
                            // normal process is not privileged enough: retry through a root copy of this app
                            let rr = RootBridge.start()
                            if rr == "ok" {
                                result = "ok (via root helper)"
                                client.onState = { RootBridge.send(HIDReports.xbox($0)) }
                            } else {
                                result = r + "\n\nRoot helper: " + rr
                                failed = true
                                enabled = false
                            }
                        }
                    } else {
                        client.onState = nil
                        VirtualHID.shared.stop()
                        RootBridge.stop()
                        result = "Off"
                    }
                }
            Text(result).font(.footnote).foregroundColor(failed || result != "Off" && result != "ok" ? .red : .secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding()
        .background(Color(.secondarySystemBackground))
        .cornerRadius(16)
    }
}
#endif
