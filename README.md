# Frostline

Cold temperature altitude corrections for instrument approaches, on Android.

**Calculator.** Enter the reported temperature, the altimeter source elevation and any published
altitudes; get the corrected altitudes with the work shown. Choose the method:

- **FIH table**: the DoD Flight Information Handbook chart, read the way AFMAN 11-202V3 does it
  (colder row, next column up, whole 5,000 ft blocks first, corrections rounded up to 10 ft).
- **ICAO formula**: ICAO Doc 8168 / ESDU 77022, solved exactly and rounded up to 10 ft.

**Approaches.** Pick an airport and an approach. Frostline downloads the FAA's coded procedures (CIFP)
and the chart (d-TPP) for the current 28-day cycle, reads every altitude on the chart, works out which
ones AFMAN 11-202V3 Table 4.4 requires you to correct at that temperature (mountainous areas, high
intermediate altitudes, snowflake airports, remote altimeter notes), and draws the corrected values on
the chart in red. A list beside it says why each altitude is or isn't corrected, and which ones to tell
ATC about.

Charts whose lettering is drawn as outlines are read with on-device text recognition.

Always check the result against the chart. You are responsible for the altitudes you fly.

## Install

Download the APK from [Releases](https://github.com/Unpiloted0852/Frostline/releases/latest).
The app checks for new versions itself (button in the top bar).

## Build

```
./gradlew :core:test          # engine, rules and chart reading against real FAA charts
./gradlew :app:assembleDebug
```

`core` is plain Kotlin (engine, CIFP parser, Table 4.4 rules, chart reader, label layout) and is
tested on the desktop with Apache PDFBox; `app` is the Compose UI with PDFBox-Android, PdfRenderer and
ML Kit text recognition.

Data: FAA CIFP and d-TPP (public domain). 14 CFR 95 Subpart B mountainous areas.
