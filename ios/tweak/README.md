# PadBridgeTweak (LiveContainer)

`PadBridgeTweak.dylib` makes a guest app (Minecraft, MeloNX, Amethyst) see a virtual game controller
fed by the Pad Bridge Android host.

1. Add `PadBridgeTweak.dylib` as a tweak in LiveContainer (global Tweaks folder, or per app), enable it for the app.
2. Start the Wi-Fi host in the Pad Bridge Android app and note its IP address and PIN.
3. Launch the guest app once. The tweak creates `Documents/padbridge.txt` in that app's data folder.
   Edit it: `host=<android ip>` and `pin=<4 digit pin>`. Launch the app again.
4. The tweak writes `Documents/padbridge.log`. If a game does not react, send that file.

This is experimental: it relies on GameController framework behaviour that Apple does not document
for software controllers, and may need adjustment per game.

## Jailbroken devices

`PadBridgeTweak-jailbreak-rootless.deb` (or `-rootful.deb` for rootful jailbreaks) injects the same tweak,
with the same bubble, straight into apps. It only activates in apps on an allow-list: Delta and Minecraft by default.
Add more bundle IDs, one per line, to `/var/jb/var/mobile/Library/PadBridge/apps.txt`
(or `/var/mobile/Library/PadBridge/apps.txt` on rootful), then relaunch the app.
