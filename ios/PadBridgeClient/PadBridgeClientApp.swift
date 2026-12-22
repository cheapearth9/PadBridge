import SwiftUI

@main
struct PadBridgeClientApp: App {
    init() {
        #if PB_JAILBREAK
        // Re-launched as root by RootBridge: act as the virtual-device helper instead of showing the UI.
        let args = CommandLine.arguments
        if let i = args.firstIndex(of: "--hid-root"), i + 1 < args.count, let parent = Int32(args[i + 1]) {
            RootHelper.run(parent: parent)
        }
        #endif
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}
