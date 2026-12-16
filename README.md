# TV Shield

Turns an Android TV box into an ad-blocking home screen.

- **Home screen:** a clean launcher (YouTube, Netflix, Onstream and other apps you pin) that replaces the stock one.
- **Ad blocker:** a built-in DNS filter, like Pi-hole, running on the box. No root needed.
- **QR code remote:** scan the code on the TV and your phone becomes a remote and settings page.

## 1. Build the app (pick one)

**Easiest, no software on your computer:**
1. Make a free GitHub account and create a new repository.
2. Upload every file from this folder (keep the folders, including `.github`).
3. Open the Actions tab, wait for "Build APK" to finish, and download `tvshield-apk`. Unzip it to get `app-debug.apk`.

**Android Studio:** open this folder, let it sync, then Build > Build APK(s).

## 2. Install on the box

On the box: Settings > About > press "Build number" 7 times. Then Developer options > turn on USB debugging (or Network debugging).

On your computer (needs `adb`):

```
adb connect BOX_IP:5555
adb install -r app-debug.apk
adb shell appops set com.tvhub SYSTEM_ALERT_WINDOW allow
adb shell dumpsys deviceidle whitelist +com.tvhub
adb shell am start -n com.tvhub/.LauncherActivity
```

Optional, make it the default home screen without the chooser:

```
adb shell cmd package set-home-activity com.tvhub/.LauncherActivity
```

No computer? Install the APK with the "Downloader" app from the TV's app store instead, then press Home and choose TV Shield, "Always".

## 3. First run

1. Android asks to allow a VPN connection. Choose **OK**. This is how the filter sees DNS lookups; no data leaves the box.
2. Scan the QR code with your phone camera. Add the page to your home screen if you like.

## 4. Whole-home blocking (rooted box)

1. Give the box a fixed address: in your router, set a DHCP reservation for it, so its IP never changes.
2. On the phone page, turn on **Protect the whole home** and approve the root (Magisk or SuperSU) pop-up on the TV. The page then shows the box's IPv4 and IPv6 addresses.
3. In your router, set the **DNS server** to the IPv4 address. If your router also hands out IPv6 DNS, set that to the IPv6 address shown, or turn it off.
4. **Backup (recommended):** set the router's second DNS to `94.140.14.14` (AdGuard DNS, which also blocks ads). If the box is ever switched off, the house keeps working.
5. Devices that ignore the router's DNS (some Chromecasts and smart TVs): on the phone's Blocking tab, copy the rules under "Devices that ignore your router" into your router's custom firewall box (Asus Merlin, DD-WRT, Tomato, OpenWrt, pfSense-style routers). Routers without custom firewall rules cannot do this.

### How it stays up

- The app checks its own DNS server every 10 seconds and restarts it if it hangs.
- If it still can't answer, it switches the whole home to **safe mode**: DNS passes straight to Cloudflare, so the internet keeps working (unfiltered) until the filter recovers.
- A small root script keeps watching even if the app itself is killed, and does the same switch.
- A background service and wake lock keep the box and Wi-Fi awake.

## Good to know

- Without root it protects this box only.
- If the box is powered off, the router's second DNS (step 4) is the only thing keeping the house online.
- DNS blocking cannot remove ads that come from the same address as the video, such as most YouTube video ads. Banner ads, in-app ads, trackers and smart-TV telemetry are what it stops.
- Apps that use their own encrypted DNS (DoH) can bypass the filter. The router rules block DNS-over-TLS but not DoH.
- IPv6 redirection on the box needs a kernel with ip6tables NAT. If yours lacks it, point the router's IPv6 DNS at the box instead.
- The phone's arrow keys work on the TV Shield home screen. Inside other apps, use the box's own remote.
- The QR code contains a private key, so only people who scan it can control the box.
