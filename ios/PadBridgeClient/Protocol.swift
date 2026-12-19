import Foundation

/// Pad Bridge wire format (see PROTOCOL.md at the repo root).
enum PBC {
    static let magic: [UInt8] = [0x50, 0x42, 0x43, 0x31] // "PBC1"
    static let port: UInt16 = 47800
    static let tHello: UInt8 = 1
    static let tState: UInt8 = 2
    static let tBye: UInt8 = 3

    static func helloPacket(pin: UInt16) -> Data {
        Data(magic + [tHello, UInt8(pin & 0xFF), UInt8(pin >> 8)])
    }

    static func byePacket() -> Data {
        Data(magic + [tBye])
    }
}

/// One snapshot of the controller. Buttons: 0 A, 1 B, 2 X, 3 Y, 4 L1, 5 R1, 6 L2, 7 R2,
/// 8 Select, 9 Start, 10 L3, 11 R3, 12 Mode.
struct PadState {
    var buttons: UInt16 = 0
    var hat: UInt8 = 8
    var lx: Int16 = 0
    var ly: Int16 = 0
    var rx: Int16 = 0
    var ry: Int16 = 0
    var lt: UInt8 = 0
    var rt: UInt8 = 0

    func pressed(_ i: Int) -> Bool {
        (buttons >> UInt16(i)) & 1 == 1
    }

    var dirX: Int {
        switch hat {
        case 1, 2, 3: return 1
        case 5, 6, 7: return -1
        default: return 0
        }
    }

    var dirY: Int {
        switch hat {
        case 0, 1, 7: return -1
        case 3, 4, 5: return 1
        default: return 0
        }
    }

    static func parse(_ data: Data) -> (seq: UInt16, state: PadState)? {
        let b = [UInt8](data)
        guard b.count >= 20, Array(b[0..<4]) == PBC.magic, b[4] == PBC.tState else { return nil }
        func u16(_ o: Int) -> UInt16 { UInt16(b[o]) | (UInt16(b[o + 1]) << 8) }
        func i16(_ o: Int) -> Int16 { Int16(bitPattern: u16(o)) }
        var s = PadState()
        s.buttons = u16(7)
        s.hat = b[9]
        s.lx = i16(10)
        s.ly = i16(12)
        s.rx = i16(14)
        s.ry = i16(16)
        s.lt = b[18]
        s.rt = b[19]
        return (u16(5), s)
    }
}
