// SystemConfigurationShim.c
//
// EasyTier's Rust dependencies (system-configuration crate pulled in by netdev and
// hyper-util) reference SCNetworkInterface* APIs that only exist in the macOS
// SystemConfiguration framework. The iOS SDK does not export them, which makes
// the Network Extension link fail with undefined symbols:
//
//   _SCNetworkInterfaceCopyAll
//   _SCNetworkInterfaceGetBSDName
//   _SCNetworkInterfaceGetInterfaceType
//   _SCNetworkInterfaceGetLocalizedDisplayName
//
// EasyTier runs in no-TUN mode inside the extension, so an empty interface list is
// sufficient. Provide minimal stubs so the static library links on iOS.

#include <CoreFoundation/CoreFoundation.h>
#include <stddef.h>

typedef const struct __SCNetworkInterface *SCNetworkInterfaceRef;

CFArrayRef SCNetworkInterfaceCopyAll(void) {
    return CFArrayCreate(kCFAllocatorDefault, NULL, 0, &kCFTypeArrayCallBacks);
}

CFStringRef SCNetworkInterfaceGetBSDName(SCNetworkInterfaceRef iface) {
    (void)iface;
    return NULL;
}

CFStringRef SCNetworkInterfaceGetInterfaceType(SCNetworkInterfaceRef iface) {
    (void)iface;
    return NULL;
}

CFStringRef SCNetworkInterfaceGetLocalizedDisplayName(SCNetworkInterfaceRef iface) {
    (void)iface;
    return NULL;
}
