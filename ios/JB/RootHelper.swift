#if PB_JAILBREAK
import Foundation
import Darwin

/// iOS refuses to let a normal (mobile) process open the kernel HID resource service (kIOReturnNotPrivileged),
/// so the app re-launches its own binary as root with `--hid-root <parentPid>`. The root copy owns the virtual
/// device and receives ready-made HID reports from the app over loopback UDP.
enum RootHelper {
    static let port: UInt16 = 47801
    static let statusPath = "/var/tmp/padbridge-root-status.txt"

    /// Runs in the root child process. Never returns.
    static func run(parent: pid_t) -> Never {
        func status(_ s: String) {
            try? s.write(toFile: statusPath, atomically: true, encoding: .utf8)
            chmod(statusPath, 0o666)
        }
        status("starting (uid \(getuid()))")
        let r = VirtualHID.shared.start()
        status(r == "ok" ? "ok" : "uid \(getuid()): \(r)")
        if r != "ok" { exit(1) }

        let fd = socket(AF_INET, SOCK_DGRAM, 0)
        var addr = sockaddr_in()
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = port.bigEndian
        addr.sin_addr.s_addr = inet_addr("127.0.0.1")
        let bound = withUnsafePointer(to: &addr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { bind(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) }
        }
        if bound != 0 { status("bind failed errno \(errno)"); exit(2) }
        var tv = timeval(tv_sec: 1, tv_usec: 0)
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, socklen_t(MemoryLayout<timeval>.size))

        var buf = [UInt8](repeating: 0, count: 64)
        while true {
            let n = recv(fd, &buf, buf.count, 0)
            if n > 0 { VirtualHID.shared.send(Array(buf[0..<n])) }
            if kill(parent, 0) != 0 { exit(0) } // app is gone
        }
    }
}

/// App side: spawns and talks to the root helper.
enum RootBridge {
    private static var pid: pid_t = 0
    private static var sock: Int32 = -1
    private static var dest = sockaddr_in()

    static func start() -> String {
        try? FileManager.default.removeItem(atPath: RootHelper.statusPath)
        if pid > 0 { kill(pid, SIGTERM); pid = 0 }

        guard let path = Bundle.main.executablePath else { return "no executable path" }
        let me = getpid()

        typealias SetPersona = @convention(c) (UnsafeMutablePointer<posix_spawnattr_t?>, UInt32, UInt32) -> Int32
        typealias SetId = @convention(c) (UnsafeMutablePointer<posix_spawnattr_t?>, UInt32) -> Int32
        let rtldDefault = UnsafeMutableRawPointer(bitPattern: -2)
        guard let a = dlsym(rtldDefault, "posix_spawnattr_set_persona_np"),
              let b = dlsym(rtldDefault, "posix_spawnattr_set_persona_uid_np"),
              let c = dlsym(rtldDefault, "posix_spawnattr_set_persona_gid_np") else { return "persona spawn API not available" }

        var attr: posix_spawnattr_t? = nil
        posix_spawnattr_init(&attr)
        defer { posix_spawnattr_destroy(&attr) }
        let ra = unsafeBitCast(a, to: SetPersona.self)(&attr, 99, 1) // 1 = override
        let rb = unsafeBitCast(b, to: SetId.self)(&attr, 0)
        let rc = unsafeBitCast(c, to: SetId.self)(&attr, 0)
        if ra != 0 || rb != 0 || rc != 0 { return "persona setup failed (\(ra),\(rb),\(rc))" }

        let args = [path, "--hid-root", String(me)]
        var argv: [UnsafeMutablePointer<CChar>?] = args.map { strdup($0) } + [nil]
        defer { for p in argv { free(p) } }
        var child: pid_t = 0
        let rs = posix_spawn(&child, path, nil, &attr, &argv, _NSGetEnviron().pointee)
        if rs != 0 { return "posix_spawn failed: \(String(cString: strerror(rs))) (needs com.apple.private.persona-mgmt)" }
        pid = child

        var waited = 0
        while waited < 40 {
            usleep(100_000); waited += 1
            if let s = try? String(contentsOfFile: RootHelper.statusPath, encoding: .utf8), !s.hasPrefix("starting") {
                if s == "ok" { openSocket(); return "ok" }
                return "root helper: \(s)"
            }
        }
        return "root helper did not answer (it probably crashed or was blocked)"
    }

    private static func openSocket() {
        if sock >= 0 { close(sock) }
        sock = socket(AF_INET, SOCK_DGRAM, 0)
        dest = sockaddr_in()
        dest.sin_family = sa_family_t(AF_INET)
        dest.sin_port = RootHelper.port.bigEndian
        dest.sin_addr.s_addr = inet_addr("127.0.0.1")
    }

    static func send(_ bytes: [UInt8]) {
        guard sock >= 0 else { return }
        withUnsafePointer(to: &dest) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                _ = sendto(sock, bytes, bytes.count, 0, sa, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }
    }

    static func stop() {
        if pid > 0 { kill(pid, SIGTERM); pid = 0 }
        if sock >= 0 { close(sock); sock = -1 }
    }
}
#endif
