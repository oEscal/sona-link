# Third-party notices

The Android application is distributed under the repository's existing GPL-3.0
license. Protocol layouts and behavior were ported/reimplemented from:

- [marconvcm/sony-device-center](https://github.com/marconvcm/sony-device-center),
  primary reference, inspected at revision
  `897022b041b7b312f6ccbd6956e5f0c6e6e76b57` for framing, V1/V2 commands,
  model profiles, noise control and EQ.
- [gst537/SonyHub](https://github.com/gst537/SonyHub/tree/ed5b3ccf69ea60d7b10429c3c04b704b327ddf15),
  MIT; listening-mode layouts, mode switching order and EQ restrictions.
- [mos9527/SonyHeadphonesClient](https://github.com/mos9527/SonyHeadphonesClient),
  MIT; generated protocol definitions for capability, preset and power-off decoding.

Protocol facts were additionally cross-checked against
[mehrshaad/nullpoint](https://github.com/mehrshaad/nullpoint/tree/a8411be30560cc86e215e39c89494c668d26fab2),
Apache-2.0, especially its audio/NC/EQ documentation and XM6 firmware 3.1.5 notes.
The V2 Table 2 device-management wire codec and confirmation behavior were also
reimplemented in Kotlin using Nullpoint's `payloads/peripheral.ts`, protocol
documentation and packet tests at the revision above. The implementation uses
the headphone's connection slots and playback-right slot, not a local Bluetooth
device list. Nullpoint copyright: (c) 2026 the Nullpoint contributors. Its
Apache-2.0 license and upstream notices are retained in `docs/licenses/` and the
APK's license assets. No JavaScript or native client from these projects is
bundled at runtime.

## MIT notice retained from Sony Device Center / SonyHub

MIT License

Copyright (c) 2020 Nir Harel, Mor Gal, Sem Visscher, jimzrt, guilhermealbm, and other contributors

Copyright (c) 2026 mos9527, Amr Satrio and other contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## Dependencies and build tooling

AndroidX/Jetpack Compose, Kotlin, kotlinx.coroutines, Gradle and the Android Gradle
plugin are used under their respective Apache-2.0 licenses. JUnit 4 is used only
for testing under EPL-1.0. See the upstream projects for their full notices.
