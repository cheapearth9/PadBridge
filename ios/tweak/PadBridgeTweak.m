// PadBridgeTweak: LiveContainer tweak that gives the guest app a virtual game controller
// fed by the Pad Bridge Android host (see PROTOCOL.md).
//
// Config: Documents/padbridge.txt in the guest app, lines "host=192.168.1.20" and "pin=1234".
// If host is missing it tries Bonjour discovery. Log: Documents/padbridge.log.

#import <Foundation/Foundation.h>
#import <GameController/GameController.h>
#import <UIKit/UIKit.h>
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

static volatile time_t pb_lastData;
@class PBBrowser;
static PBBrowser *pb_browser;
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
                pb_lastData = now;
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


// ---------------------------------------------------------------- settings + floating bubble UI

static void pb_saveConfig(void) {
    NSString *path = [pb_docs() stringByAppendingPathComponent:@"padbridge.txt"];
    NSString *txt = [NSString stringWithFormat:@"# Pad Bridge tweak config (also editable from the in-game bubble)\nhost=%@\npin=%d\n", pb_host ?: @"", pb_pin];
    [txt writeToFile:path atomically:NO encoding:NSUTF8StringEncoding error:nil];
}

static void pb_connectWith(NSString *host, int pin) {
    pb_host = host.length ? host : nil;
    pb_pin = pin;
    pb_saveConfig();
    @synchronized (pb_lock) { pb_addr = nil; }
    pb_setPresent(NO);
    pb_lastData = 0;
    if (pb_host.length) {
        dispatch_async(dispatch_get_global_queue(QOS_CLASS_UTILITY, 0), ^{ pb_resolveHost(); });
    } else {
        if (!pb_browser) pb_browser = [[PBBrowser alloc] init];
        [pb_browser start];
    }
}

static NSString *pb_statusText(void) {
    NSData *a; @synchronized (pb_lock) { a = pb_addr; }
    if (pb_present) return @"Connected";
    if (!a) return pb_host.length ? @"Resolving host..." : @"Searching (enter the phone IP)";
    return @"Waiting for data (check PIN / Wi-Fi host on)";
}

@interface PBWindow : UIWindow
@end
@implementation PBWindow
- (UIView *)hitTest:(CGPoint)p withEvent:(UIEvent *)e {
    UIView *v = [super hitTest:p withEvent:e];
    return (v == self || v == self.rootViewController.view) ? nil : v;
}
@end

@interface PBUI : UIViewController <UITextFieldDelegate>
@property (nonatomic, strong) UIButton *bubble;
@property (nonatomic, strong) UIView *panel;
@property (nonatomic, strong) UILabel *status;
@property (nonatomic, strong) UITextField *hostField, *pinField;
@property (nonatomic, assign) BOOL hidden_;
@property (nonatomic, strong) NSTimer *timer;
@property (nonatomic, weak) UIWindow *prevKey;
@end

static PBWindow *pb_window;
static PBUI *pb_ui;

@implementation PBUI
- (void)loadView {
    UIView *v = [[UIView alloc] init];
    v.backgroundColor = UIColor.clearColor;
    self.view = v;
}
- (void)viewDidLoad {
    [super viewDidLoad];
    CGRect b = self.view.bounds;

    self.bubble = [UIButton buttonWithType:UIButtonTypeCustom];
    self.bubble.frame = CGRectMake(b.size.width - 70, b.size.height * 0.35, 48, 48);
    self.bubble.backgroundColor = [UIColor colorWithWhite:0.1 alpha:0.75];
    self.bubble.layer.cornerRadius = 24;
    self.bubble.layer.borderWidth = 2;
    self.bubble.layer.borderColor = UIColor.grayColor.CGColor;
    [self.bubble setTitle:@"\U0001F3AE" forState:UIControlStateNormal];
    [self.bubble addTarget:self action:@selector(tapBubble) forControlEvents:UIControlEventTouchUpInside];
    [self.bubble addGestureRecognizer:[[UIPanGestureRecognizer alloc] initWithTarget:self action:@selector(drag:)]];
    [self.view addSubview:self.bubble];

    UIView *p = [[UIView alloc] initWithFrame:CGRectMake(0, 0, 290, 232)];
    p.backgroundColor = [UIColor colorWithWhite:0.08 alpha:0.96];
    p.layer.cornerRadius = 16;
    p.hidden = YES;
    self.panel = p;
    [self.view addSubview:p];

    UILabel *t = [[UILabel alloc] initWithFrame:CGRectMake(16, 10, 258, 22)];
    t.text = @"Pad Bridge";
    t.textColor = UIColor.whiteColor;
    t.font = [UIFont boldSystemFontOfSize:17];
    [p addSubview:t];

    self.status = [[UILabel alloc] initWithFrame:CGRectMake(16, 34, 258, 34)];
    self.status.numberOfLines = 2;
    self.status.font = [UIFont systemFontOfSize:13];
    self.status.textColor = UIColor.lightGrayColor;
    [p addSubview:self.status];

    self.hostField = [self field:CGRectMake(16, 74, 258, 36) placeholder:@"Android phone IP (e.g. 192.168.1.20)"];
    self.hostField.keyboardType = UIKeyboardTypeNumbersAndPunctuation;
    self.hostField.text = pb_host;
    self.pinField = [self field:CGRectMake(16, 116, 258, 36) placeholder:@"PIN (4 digits)"];
    self.pinField.keyboardType = UIKeyboardTypeNumberPad;
    self.pinField.text = pb_pin ? [NSString stringWithFormat:@"%d", pb_pin] : @"";

    UIButton *c = [self button:@"Connect" x:16 w:258 y:160 color:[UIColor colorWithRed:0.2 green:0.55 blue:0.95 alpha:1] action:@selector(doConnect)];
    UIButton *h = [self button:@"Hide" x:16 w:123 y:196 color:[UIColor colorWithWhite:0.3 alpha:1] action:@selector(doHide)];
    UIButton *d = [self button:@"Dismiss" x:151 w:123 y:196 color:[UIColor colorWithRed:0.75 green:0.25 blue:0.25 alpha:1] action:@selector(doDismiss)];
    [p addSubview:c]; [p addSubview:h]; [p addSubview:d];

    self.timer = [NSTimer scheduledTimerWithTimeInterval:0.5 repeats:YES block:^(NSTimer *t) { [self refresh]; }];
    [self refresh];
}
- (UITextField *)field:(CGRect)f placeholder:(NSString *)ph {
    UITextField *x = [[UITextField alloc] initWithFrame:f];
    x.backgroundColor = [UIColor colorWithWhite:0.18 alpha:1];
    x.textColor = UIColor.whiteColor;
    x.layer.cornerRadius = 8;
    x.attributedPlaceholder = [[NSAttributedString alloc] initWithString:ph attributes:@{NSForegroundColorAttributeName: UIColor.grayColor}];
    x.leftView = [[UIView alloc] initWithFrame:CGRectMake(0, 0, 10, 10)];
    x.leftViewMode = UITextFieldViewModeAlways;
    x.autocorrectionType = UITextAutocorrectionTypeNo;
    x.autocapitalizationType = UITextAutocapitalizationTypeNone;
    x.delegate = self;
    [self.panel addSubview:x];
    return x;
}
- (UIButton *)button:(NSString *)t x:(CGFloat)x w:(CGFloat)w y:(CGFloat)y color:(UIColor *)c action:(SEL)a {
    UIButton *b = [UIButton buttonWithType:UIButtonTypeSystem];
    b.frame = CGRectMake(x, y, w, 34);
    b.backgroundColor = c;
    b.layer.cornerRadius = 8;
    [b setTitle:t forState:UIControlStateNormal];
    [b setTitleColor:UIColor.whiteColor forState:UIControlStateNormal];
    [b addTarget:self action:a forControlEvents:UIControlEventTouchUpInside];
    return b;
}
- (void)refresh {
    self.status.text = pb_statusText();
    self.bubble.layer.borderColor = (pb_present ? UIColor.greenColor : UIColor.grayColor).CGColor;
}
- (BOOL)textFieldShouldReturn:(UITextField *)f { [f resignFirstResponder]; return YES; }
- (void)drag:(UIPanGestureRecognizer *)g {
    CGPoint t = [g translationInView:self.view];
    CGPoint c = CGPointMake(self.bubble.center.x + t.x, self.bubble.center.y + t.y);
    CGSize s = self.view.bounds.size;
    c.x = MAX(24, MIN(s.width - 24, c.x));
    c.y = MAX(24, MIN(s.height - 24, c.y));
    self.bubble.center = c;
    [g setTranslation:CGPointZero inView:self.view];
    if (self.panel.hidden == NO) [self placePanel];
}
- (void)placePanel {
    CGSize s = self.view.bounds.size;
    CGFloat x = MAX(8, MIN(s.width - 298, self.bubble.center.x - 145));
    CGFloat y = self.bubble.center.y + 32;
    if (y + 232 > s.height - 8) y = self.bubble.center.y - 32 - 232;
    self.panel.frame = CGRectMake(x, MAX(8, y), 290, 232);
}
- (void)tapBubble {
    if (self.hidden_) { [self setHiddenTab:NO]; return; }
    if (self.panel.hidden) {
        self.hostField.text = pb_host;
        self.pinField.text = pb_pin ? [NSString stringWithFormat:@"%d", pb_pin] : @"";
        [self placePanel];
        self.panel.hidden = NO;
        self.prevKey = nil;
        for (UIWindow *w in UIApplication.sharedApplication.windows) if (w.isKeyWindow && w != pb_window) self.prevKey = w;
        [pb_window makeKeyWindow];
    } else {
        [self closePanel];
    }
}
- (void)closePanel {
    [self.view endEditing:YES];
    self.panel.hidden = YES;
    [self.prevKey makeKeyWindow];
}
- (void)doConnect {
    [self.view endEditing:YES];
    NSString *h = [self.hostField.text stringByTrimmingCharactersInSet:NSCharacterSet.whitespaceCharacterSet];
    pb_connectWith(h, self.pinField.text.intValue);
    [self closePanel];
}
- (void)setHiddenTab:(BOOL)hide {
    self.hidden_ = hide;
    CGSize s = self.view.bounds.size;
    if (hide) {
        BOOL left = self.bubble.center.x < s.width / 2;
        [UIView animateWithDuration:0.2 animations:^{
            self.bubble.bounds = CGRectMake(0, 0, 14, 60);
            self.bubble.center = CGPointMake(left ? 7 : s.width - 7, self.bubble.center.y);
            self.bubble.layer.cornerRadius = 7;
            self.bubble.alpha = 0.35;
            self.bubble.titleLabel.alpha = 0;
        }];
    } else {
        BOOL left = self.bubble.center.x < s.width / 2;
        [UIView animateWithDuration:0.2 animations:^{
            self.bubble.bounds = CGRectMake(0, 0, 48, 48);
            self.bubble.center = CGPointMake(left ? 34 : s.width - 34, self.bubble.center.y);
            self.bubble.layer.cornerRadius = 24;
            self.bubble.alpha = 1;
            self.bubble.titleLabel.alpha = 1;
        }];
    }
}
- (void)doHide { [self closePanel]; [self setHiddenTab:YES]; }
- (void)doDismiss {
    [self closePanel];
    [self.timer invalidate];
    pb_window.hidden = YES;
    pb_window = nil;
    pb_ui = nil;
    pb_log(@"bubble dismissed until the app is relaunched");
}
@end

static void pb_showBubble(int attempt) {
    if (pb_window) return;
    UIWindowScene *scene = nil;
    for (UIScene *sc in UIApplication.sharedApplication.connectedScenes) {
        if (![sc isKindOfClass:[UIWindowScene class]]) continue;
        if (sc.activationState == UISceneActivationStateForegroundActive) { scene = (UIWindowScene *)sc; break; }
        if (!scene) scene = (UIWindowScene *)sc;
    }
    if (attempt % 5 == 0) pb_log(@"bubble attempt %d, scene=%@", attempt, scene ? @"found" : @"none");
    if ((!scene || scene.activationState != UISceneActivationStateForegroundActive) && attempt < 20) {
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(1 * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{ pb_showBubble(attempt + 1); });
        return;
    }
    pb_window = scene ? [[PBWindow alloc] initWithWindowScene:scene] : [[PBWindow alloc] initWithFrame:UIScreen.mainScreen.bounds];
    pb_window.windowLevel = UIWindowLevelAlert + 1000;
    pb_window.backgroundColor = UIColor.clearColor;
    pb_ui = [[PBUI alloc] init];
    pb_window.rootViewController = pb_ui;
    pb_window.hidden = NO;
    pb_log(@"bubble shown (scene=%@)", scene ? @"yes" : @"no");
}

// ---------------------------------------------------------------- entry point

#ifdef PB_SYSTEM
// Jailbreak build: the dylib is injected into every UIKit app, so only continue in apps on the allow-list.
static BOOL pb_appAllowed(void) {
    NSString *bid = [[NSBundle mainBundle] bundleIdentifier] ?: @"";
    if (!bid.length || [bid hasPrefix:@"com.apple."]) return NO;
    NSMutableSet *ids = [NSMutableSet setWithArray:@[ @"com.rileytestut.Delta", @"com.mojang.minecraftpe" ]];
    for (NSString *path in @[ @"/var/jb/var/mobile/Library/PadBridge/apps.txt", @"/var/mobile/Library/PadBridge/apps.txt" ]) {
        NSString *txt = [NSString stringWithContentsOfFile:path encoding:NSUTF8StringEncoding error:nil];
        for (NSString *l in [txt componentsSeparatedByString:@"\n"]) {
            NSString *t = [l stringByTrimmingCharactersInSet:NSCharacterSet.whitespaceAndNewlineCharacterSet];
            if (t.length && ![t hasPrefix:@"#"]) [ids addObject:t];
        }
    }
    return [ids containsObject:bid];
}
#endif

__attribute__((constructor)) static void pb_init(void) {
#ifdef PB_SYSTEM
    if (!pb_appAllowed()) return;
#endif
    pb_lock = [NSObject new];
    NSString *path = [pb_docs() stringByAppendingPathComponent:@"padbridge.log"];
    [[NSFileManager defaultManager] removeItemAtPath:path error:nil];
    pb_log(@"PadBridgeTweak loaded in %@", [[NSBundle mainBundle] bundleIdentifier]);
    pb_readConfig();

    dispatch_async(dispatch_get_main_queue(), ^{
        pb_showBubble(0);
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
