# Pad Bridge network protocol (v1)

UDP, little-endian. The Android phone is the **host** (UDP port 47800), the iOS device is the **client**.
Discovery: the host advertises Bonjour/mDNS service `_padbridge._udp` (the client can also connect by IP).

All packets start with the 4-byte magic `PBC1` (0x50 0x42 0x43 0x31), then a 1-byte type.

| type | name  | direction      | layout after magic+type                                     |
|------|-------|----------------|-------------------------------------------------------------|
| 1    | HELLO | client -> host | `pin:u16`. Sent every 1 s; also acts as keepalive.          |
| 2    | STATE | host -> client | see below (20 bytes total)                                  |
| 3    | BYE   | client -> host | none                                                        |

The host streams STATE to the last client that sent a HELLO with the correct PIN (shown in the Android app).
It stops after 4 s without a HELLO. STATE is sent on every input change and at least every 500 ms.

## STATE (20 bytes)

| offset | size | field                                                                 |
|--------|------|-----------------------------------------------------------------------|
| 0      | 4    | magic `PBC1`                                                          |
| 4      | 1    | type = 2                                                              |
| 5      | 2    | seq (u16, wraps; drop packets that are not newer)                     |
| 7      | 2    | buttons bitmask (after the user's remapping)                          |
| 9      | 1    | hat: 0 up, 1 up-right, 2 right ... 7 up-left, 8 neutral              |
| 10     | 2    | left stick X (i16, -32767..32767, right = +)                          |
| 12     | 2    | left stick Y (i16, down = +)                                          |
| 14     | 2    | right stick X                                                         |
| 16     | 2    | right stick Y                                                         |
| 18     | 1    | left trigger (0..255)                                                 |
| 19     | 1    | right trigger (0..255)                                                |

Button bits: 0 A, 1 B, 2 X, 3 Y, 4 L1, 5 R1, 6 L2, 7 R2, 8 Select, 9 Start, 10 L3, 11 R3, 12 Mode.

Security: the PIN only keeps strangers on the same network from taking the stream. Packets are not encrypted.
