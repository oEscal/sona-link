# Gallery provenance and reproduction

All images in this directory use reproducible sample state and fictional host
names/addresses. No physical headset, Pixel, or watch was connected for these
captures. They do not establish hardware or paired Data Layer compatibility.

| Images | Capture surface | Fixture |
| --- | --- | --- |
| phone-light, phone-dark, phone-devices | Native Compose render under Robolectric API 35 | UiRenderTest, WH-1000XM6, 82% |
| firmware-banner, firmware-details | Native Compose render under Robolectric API 35 | UiRenderTest, WH-1000XM6 on 3.0.0 with 3.1.5 listed, before and after Discard |
| firmware-notification | Android expanded notification RemoteViews under Robolectric API 35 | FirmwareUpdatesTest, same example using the posted notification, without the system shade |
| phone-quick-settings-preview | Native Compose **presentation preview**, not System UI | Production TilePresentation, ANC + Cinema active |
| watch-home, watch-noise, watch-listening, watch-devices | Native Wear Compose controls under Robolectric API 35, 227dp round configuration | WatchFixtures, Ambient 17, Background Music, Café |
| widget-active-anc, widget-active-cinema | Glance Wear large round renderer previews | One fixture with ANC and Cinema active together |
| widget-*-small, widget-*-large | Actual Glance Wear/Remote Compose **renderer previews**, not the watch launcher | WearWidgetPreview with documented RoundSmall/LargeWidgetPreviewParams |

Phone host labels “My phone” and “Work laptop” and watch labels “Example Pixel”
and “Example laptop” are fictional. Addresses in the fixtures are AA:BB:CC:DD:EE:xx;
the selected-headphone phone fixture uses 11:22:33:44:55:66. No personal device
identifiers appear.

The watch app uses the platform screen shape when deployed. The square app image
extent here is the native test capture, not a photograph of a watch. Widget previews
include the official provider's safe padding; the real host masks them to its
container shape. The small and large widget images are separate renders.

Reproduce with JDK 21, the SDK and dependencies described in the main README:

```sh
./gradlew :app:testDebugUnitTest :wear:testDebugUnitTest --rerun-tasks
python3 tools/update_screenshots.py
python3 tools/update_screenshots.py --check
```

The capture tests write PNGs to `app/build/ui-previews/` and
`wear/build/ui-previews/`. The update script copies them without image editing.
Review the changed PNGs and captions before committing them. Android Studio can
also render the same widget content using WearWidgetPreview.

Actual phone System UI and Wear OS 7 launcher captures should be added after a
device/emulator is available. Label them separately, record renderer/OS versions,
and keep fictional demo data. This environment has no KVM and no booted emulator,
so no System UI capture is represented as completed.
