# Migaki

A quiet Android app for the Philips Sonicare Series 7100 (HX742X). No account, no internet permission.

- **Brush**: a ring of 28 teeth guides you round the mouth, 20 seconds a step, as in a mirror. A tooth turns red when you press too hard.
- **Days**: every day is a circle, top half morning, bottom half evening. Brushings done without the phone are read from the brush later.
- **Pressure**: tap a brushing. Seconds too hard, normal and light, as the brush counted them, and the moments of too much pressure if the phone was watching. The brush reports levels, not grams. The 150 g on that page: McCracken et al., J Clin Periodontol 2003, https://pubmed.ncbi.nlm.nih.gov/12716332/
- **Care**: days left in the brush head, battery, name, log.

- **Widget**: in red or black. The last brushing and the last seven days; it follows the brush whose name you tapped last.

The ring shows where you *should* be. The 7100 has no motion sensor, so no app can see where you are.

## Install
Every push builds an APK and puts it on the Releases page. Open that page on the phone and tap `migaki.apk`.

## If it does not connect
The brush talks to one app at a time: close the Philips app, or remove the brush under Settings, Bluetooth, and pair again. Then Care, Share log.

Not affiliated with Philips. Protocol credits are in NOTICE.
