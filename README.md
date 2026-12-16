# Emergency Response Sign

Android app (v0.3.0) that controls two iPixel Color LED panels (the "Devil's Eye" car panels) over Bluetooth.
Designed by 609Software LLC.

## What it does
- Scan Bluetooth, list LED panels, Connect / Disconnect each one
- Panel 1 / Panel 2 numbers remembered per panel (Identify, Swap 1 / 2)
- Marquee that runs across both panels (Side by side or Stacked), speed slider
- Red only; panels start blank when they connect
- Brightness, panels on / off

## Getting the install file
Every time code is pushed to this GitHub repository, GitHub builds the app automatically:
1. Open the repository on GitHub and click the **Actions** tab.
2. Click the newest **Build Emergency Response Sign app** run (green check mark = done).
3. At the bottom under **Artifacts**, download **EmergencyResponseSign-app** (a zip).
4. Unzip it to get **EmergencyResponseSign.apk**, copy it to the phone and open it to install
   (Android will ask to allow installs from that app the first time).

Close the iPixel Color app (and the older Car Chase Leds app) before using this one: each panel accepts only one connection at a time.
