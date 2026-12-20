// PadBridgeTweak: LiveContainer tweak that gives the guest app a virtual game controller
// fed by the Pad Bridge Android host (see PROTOCOL.md).
//
// Config: Documents/padbridge.txt in the guest app, lines "host=192.168.1.20" and "pin=1234".
// If host is missing it tries Bonjour discovery. Log: Documents/padbridge.log.

#import <Foundation/Foundation.h>
#import <GameController/GameController.h>
#import <objc/runtime.h>
#import <objc/message.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include <arpa/inet.h>
#include <netdb.h>
#include <unistd.h>
#include <string.h>
#include <pthread.h>
#include <errno.h>

#pragma clang diagnostic ignored "-Wdeprecated-declarations"


#define PB_PORT 47800

// ---------------------------------------------------------------- logging

static NSString *pb_docs(void) {
    return NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, YES).firstObject;
}

static void pb_log(NSString *fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    NSString *s = [[NSString alloc] initWithFormat:fmt arguments:ap];
    va_end(ap);
    NSLog(@"[PadBridge] %@", s);
    NSString *path = [pb_docs() stringByAppendingPathComponent:@"padbridge.log"];
    NSString *line = [NSString stringWithFormat:@"%@ %@\n", [NSDate date], s];
    NSFileHandle *h = [NSFileHandle fileHandleForWritingAtPath:path];
    if (!h) {
        [line writeToFile:path atomically:NO encoding:NSUTF8StringEncoding error:nil];
        return;
    }
    [h seekToEndOfFile];
    [h writeData:[line dataUsingEncoding:NSUTF8StringEncoding]];
    [h closeFile];
}

// ---------------------------------------------------------------- virtual controller

static GCController *pb_ctrl;
static GCExtendedGamepadSnapshot *pb_pad;
static volatile BOOL pb_present;

@interface PBVirtualController : GCController
@end

@implementation PBVirtualController
- (GCExtendedGamepad *)extendedGamepad { return pb_pad; }
- (GCGamepad *)gamepad { return nil; }
- (GCMicroGamepad *)microGamepad { return nil; }
- (GCPhysicalInputProfile *)physicalInputProfile { return pb_pad; }
- (NSString *)vendorName { return @"Pad Bridge"; }
- (NSString *)productCategory { return @"Xbox One"; }
- (BOOL)isAttachedToDevice { return YES; }
- (dispatch_queue_t)handlerQueue { return dispatch_get_main_queue(); }
- (void)setHandlerQueue:(dispatch_queue_t)q {}
- (GCControllerPlayerIndex)playerIndex { return GCControllerPlayerIndex1; }
- (void)setPlayerIndex:(GCControllerPlayerIndex)i {}
- (GCDeviceBattery *)battery { return nil; }
- (GCMotion *)motion { return nil; }
- (GCDeviceLight *)light { return nil; }
- (GCDeviceHaptics *)haptics { return nil; }
@end

static NSArray *(*pb_orig_controllers)(id, SEL);
static NSArray *pb_controllers(id self, SEL _cmd) {
    NSArray *o = pb_orig_controllers ? pb_orig_controllers(self, _cmd) : @[];
    if (!o) o = @[];
    if (pb_present && pb_ctrl && ![o containsObject:pb_ctrl]) {
        NSMutableArray *m = [o mutableCopy];
        [m addObject:pb_ctrl];
        return m;
    }
    return o;
}

static void pb_setButton(GCControllerButtonInput *b, BOOL on) {
    if (!b) return;
    float v = on ? 1.0f : 0.0f;
    SEL sels[2] = { NSSelectorFromString(@"setValue:"), NSSelectorFromString(@"_setValue:") };
    for (int i = 0; i < 2; i++) {
        if ([b respondsToSelector:sels[i]]) {
            ((void (*)(id, SEL, float))objc_msgSend)(b, sels[i], v);
            return;
        }
    }
}

static void pb_makeController(void) {
    pb_ctrl = (GCController *)class_createInstance([PBVirtualController class], 0);
    GCExtendedGamepadSnapshotData d;
    memset(&d, 0, sizeof(d));
    d.version = 0x0100;
    d.size = sizeof(d);
    NSData *nd = NSDataFromGCExtendedGamepadSnapshotData(&d);
    pb_pad = [[GCExtendedGamepadSnapshot alloc] initWithController:pb_ctrl snapshotData:nd];
    pb_log(@"virtual controller created: ctrl=%@ pad=%@", pb_ctrl ? @"ok" : @"nil", pb_pad ? @"ok" : @"nil");

    Method m = class_getClassMethod([GCController class], @selector(controllers));
    if (m) {
        pb_orig_controllers = (NSArray * (*)(id, SEL))method_getImplementation(m);
        method_setImplementation(m, (IMP)pb_controllers);
        pb_log(@"+[GCController controllers] hooked");
    }
}

static void pb_setPresent(BOOL present) {
    if (pb_present == present) return;
    pb_present = present;
    pb_log(@"host %@", present ? @"connected, controller added" : @"lost, controller removed");
    if (!pb_ctrl) return;
    [[NSNotificationCenter defaultCenter]
        postNotificationName:(present ? GCControllerDidConnectNotification : GCControllerDidDisconnectNotification)
                      object:pb_ctrl];
}

static void pb_apply(const uint8_t *b) {
    uint16_t buttons = (uint16_t)(b[7] | (b[8] << 8));
    uint8_t hat = b[9];
    int16_t lx = (int16_t)(b[10] | (b[11] << 8));
    int16_t ly = (int16_t)(b[12] | (b[13] << 8));
    int16_t rx = (int16_t)(b[14] | (b[15] << 8));
    int16_t ry = (int16_t)(b[16] | (b[17] << 8));
    uint8_t lt = b[18], rt = b[19];

    float dx = 0, dy = 0;
    switch (hat) {
        case 0: dy = 1; break;
        case 1: dy = 1; dx = 1; break;
        case 2: dx = 1; break;
        case 3: dy = -1; dx = 1; break;
        case 4: dy = -1; break;
        case 5: dy = -1; dx = -1; break;
        case 6: dx = -1; break;
        case 7: dy = 1; dx = -1; break;
        default: break;
    }

    GCExtendedGamepadSnapshotData d;
    memset(&d, 0, sizeof(d));
    d.version = 0x0100;
    d.size = sizeof(d);
    d.dpadX = dx;
    d.dpadY = dy;
    d.buttonA = (buttons & (1 << 0)) ? 1.0f : 0.0f;
    d.buttonB = (buttons & (1 << 1)) ? 1.0f : 0.0f;
    d.buttonX = (buttons & (1 << 2)) ? 1.0f : 0.0f;
    d.buttonY = (buttons & (1 << 3)) ? 1.0f : 0.0f;
    d.leftShoulder = (buttons & (1 << 4)) ? 1.0f : 0.0f;
    d.rightShoulder = (buttons & (1 << 5)) ? 1.0f : 0.0f;
    d.leftThumbstickX = lx / 32767.0f;
    d.leftThumbstickY = -ly / 32767.0f;
    d.rightThumbstickX = rx / 32767.0f;
    d.rightThumbstickY = -ry / 32767.0f;
    d.leftTrigger = lt / 255.0f;
    d.rightTrigger = rt / 255.0f;
    NSData *nd = NSDataFromGCExtendedGamepadSnapshotData(&d);

    dispatch_async(dispatch_get_main_queue(), ^{
        if (!pb_pad) return;
        pb_setPresent(YES);
        pb_pad.snapshotData = nd;
        pb_setButton(pb_pad.buttonMenu, (buttons & (1 << 9)) != 0);
        pb_setButton(pb_pad.buttonOptions, (buttons & (1 << 8)) != 0);
        pb_setButton(pb_pad.buttonHome, (buttons & (1 << 12)) != 0);
        pb_setButton(pb_pad.leftThumbstickButton, (buttons & (1 << 10)) != 0);
        pb_setButton(pb_pad.rightThumbstickButton, (buttons & (1 << 11)) != 0);
    });
}

// ---------------------------------------------------------------- config and discovery

static NSString *pb_host;
static int pb_pin;
static NSData *pb_addr; // sockaddr of the host
static NSObject *pb_lock;

static void pb_readConfig(void) {
    NSString *path = [pb_docs() stringByAppendingPathComponent:@"padbridge.txt"];
    NSString *txt = [NSString stringWithContentsOfFile:path encoding:NSUTF8StringEncoding error:nil];
    if (!txt) {
        NSString *tmpl = @"# Pad Bridge tweak config\n# host: IP of the Android phone (shown in the Pad Bridge Android app). Remove to try auto-discovery.\n# pin: the 4-digit PIN from the Android app\nhost=\npin=\n";
        [tmpl writeToFile:path atomically:NO encoding:NSUTF8StringEncoding error:nil];
        pb_log(@"created template %@", path);
        return;
    }
    for (NSString *raw in [txt componentsSeparatedByString:@"\n"]) {
        NSString *line = [raw stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
        if ([line hasPrefix:@"#"] || line.length == 0) continue;
        NSRange eq = [line rangeOfString:@"="];
        if (eq.location == NSNotFound) continue;
        NSString *k = [[line substringToIndex:eq.location] stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceCharacterSet]];
        NSString *v = [[line substringFromIndex:eq.location + 1] stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceCharacterSet]];
        if ([k isEqualToString:@"host"] && v.length) pb_host = v;
        if ([k isEqualToString:@"pin"]) pb_pin = v.intValue;
    }
    pb_log(@"config: host=%@ pin=%d", pb_host ?: @"(auto)", pb_pin);
}

static void pb_resolveHost(void) {
    struct addrinfo hints, *res = NULL;
    memset(&hints, 0, sizeof(hints));
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_DGRAM;
    if (getaddrinfo(pb_host.UTF8String, "47800", &hints, &res) == 0 && res) {
        @synchronized (pb_lock) { pb_addr = [NSData dataWithBytes:res->ai_addr length:res->ai_addrlen]; }
        pb_log(@"resolved %@", pb_host);
        freeaddrinfo(res);
    } else {
        pb_log(@"could not resolve %@", pb_host);
    }
}

@interface PBBrowser : NSObject <NSNetServiceBrowserDelegate, NSNetServiceDelegate>
@property (nonatomic, strong) NSNetServiceBrowser *browser;
@property (nonatomic, strong) NSMutableArray<NSNetService *> *services;
@end

@implementation PBBrowser
- (void)start {
    self.services = [NSMutableArray array];
    self.browser = [[NSNetServiceBrowser alloc] init];
    self.browser.delegate = self;
    [self.browser searchForServicesOfType:@"_padbridge._udp." inDomain:@"local."];
    pb_log(@"browsing for _padbridge._udp");
}
- (void)netServiceBrowser:(NSNetServiceBrowser *)b didFindService:(NSNetService *)s moreComing:(BOOL)more {
    pb_log(@"found service %@", s.name);
    [self.services addObject:s];
    s.delegate = self;
    [s resolveWithTimeout:5.0];
}
- (void)netServiceBrowser:(NSNetServiceBrowser *)b didNotSearch:(NSDictionary<NSString *, NSNumber *> *)err {
    pb_log(@"bonjour search failed: %@ (use host= in padbridge.txt)", err);
}
- (void)netServiceDidResolveAddress:(NSNetService *)s {
    for (NSData *a in s.addresses) {
        const struct sockaddr *sa = a.bytes;
        if (sa->sa_family == AF_INET) {
            @synchronized (pb_lock) { pb_addr = a; }
            pb_log(@"resolved %@ via bonjour", s.name);
            return;
        }
    }
    if (s.addresses.count) {
        @synchronized (pb_lock) { pb_addr = s.addresses.firstObject; }
        pb_log(@"resolved %@ via bonjour (non-IPv4)", s.name);
    }
}
- (void)netService:(NSNetService *)s didNotResolve:(NSDictionary<NSString *, NSNumber *> *)err {
    pb_log(@"bonjour resolve failed: %@", err);
}
@end

static PBBrowser *pb_browser;

// ---------------------------------------------------------------- network thread

static void *pb_net(void *arg) {
    uint16_t lastSeq = 0;
    BOOL haveSeq = NO;
    while (1) {
        NSData *addr;
        @synchronized (pb_lock) { addr = pb_addr; }
        if (!addr) { sleep(1); continue; }

        const struct sockaddr *sa = addr.bytes;
        int fd = socket(sa->sa_family, SOCK_DGRAM, 0);
        if (fd < 0) { sleep(1); continue; }
        struct timeval tv = { 1, 0 };
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
        if (connect(fd, sa, (socklen_t)addr.length) != 0) {
            pb_log(@"connect() failed: %s", strerror(errno));
            close(fd);
            sleep(2);
            continue;
        }
        pb_log(@"streaming from host");

        time_t lastHello = 0, lastData = time(NULL);
        long packets = 0;
        time_t lastReport = time(NULL);
        while (1) {
            time_t now = time(NULL);
            if (now - lastHello >= 1) {
                uint8_t hello[7] = { 'P', 'B', 'C', '1', 1, (uint8_t)(pb_pin & 0xFF), (uint8_t)((pb_pin >> 8) & 0xFF) };
                send(fd, hello, sizeof(hello), 0);
                lastHello = now;
            }
            uint8_t buf[64];
            ssize_t n = recv(fd, buf, sizeof(buf), 0);
            if (n >= 20 && buf[0] == 'P' && buf[1] == 'B' && buf[2] == 'C' && buf[3] == '1' && buf[4] == 2) {
                uint16_t seq = (uint16_t)(buf[5] | (buf[6] << 8));
                if (!haveSeq || (int16_t)(seq - lastSeq) > 0) {
                    haveSeq = YES;
                    lastSeq = seq;
                    pb_apply(buf);
                    packets++;
                }
                lastData = now;
            }
            if (now - lastData > 5) {
                dispatch_async(dispatch_get_main_queue(), ^{ pb_setPresent(NO); });
                haveSeq = NO;
                lastData = now; // avoid spamming
            }
            if (now - lastReport >= 10) {
                pb_log(@"%ld state packets in the last 10 s", packets);
                packets = 0;
                lastReport = now;
            }
            NSData *cur;
            @synchronized (pb_lock) { cur = pb_addr; }
            if (![cur isEqualToData:addr]) break; // host changed
        }
        close(fd);
    }
    return NULL;
}

// ---------------------------------------------------------------- entry point

__attribute__((constructor)) static void pb_init(void) {
    pb_lock = [NSObject new];
    NSString *path = [pb_docs() stringByAppendingPathComponent:@"padbridge.log"];
    [[NSFileManager defaultManager] removeItemAtPath:path error:nil];
    pb_log(@"PadBridgeTweak loaded in %@", [[NSBundle mainBundle] bundleIdentifier]);
    pb_readConfig();

    dispatch_async(dispatch_get_main_queue(), ^{
        pb_makeController();
        if (pb_host.length) {
            pb_resolveHost();
        } else {
            pb_browser = [[PBBrowser alloc] init];
            [pb_browser start];
        }
        pthread_t t;
        pthread_create(&t, NULL, pb_net, NULL);
    });
}
