# Frostline

Cold temperature altitude corrections for instrument approaches, on Android.

**Calculator.** Enter the reported temperature, the altimeter source elevation and any published
altitudes; get the corrected altitudes with the work shown. Choose the method:

- **FIH table**: the DoD Flight Information Handbook chart, read the way AFMAN 11-202V3 does it
  (colder row, next column up, whole 5,000 ft blocks first, corrections rounded up to 10 ft).
- **ICAO formula**: ICAO Doc 8168 / ESDU 77022, solved exactly and rounded up to 10 ft.
- **CENOR**: the CENOR FLIP Altitude Correction Chart, interpolated the way its worked example does
  (corrections rounded up to 20 ft, altitudes to fly up to the next 100 ft except a DA/MDA).

**Approaches.** Pick an airport and an approach. Frostline downloads the FAA's coded procedures (CIFP)
and the chart (d-TPP) for the current 28-day cycle, reads every altitude on the chart, works out which
ones AFMAN 11-202V3 Table 4.4 requires you to correct at that temperature (mountainous areas, high
intermediate altitudes, snowflake airports, remote altimeter notes), and draws the corrected values on
the chart in red. A list beside it says why each altitude is or isn't corrected, and which ones to tell
ATC about. Tap METAR beside the temperature to take it from the airfield's latest METAR.

**CENOR (Europe).** Switch the Approaches tab to CENOR and choose the volumes you fly from:
Belgium, Denmark, the Netherlands and Norway; Germany; the Czech Republic and Poland. Frostline downloads
the current CENOR FLIP edition from the German Military AIS, keeps each approach chart, and corrects
them under CENOR's rule: at 0°C or colder, every procedure altitude below the transition level, the MSA
and the emergency safe altitude, with ATC told.

Charts whose lettering is drawn as outlines are read with on-device text recognition.

A new CENOR edition comes out every eight weeks. Frostline checks for it twice a day on Wi-Fi and
downloads the volumes you use; a new edition fetched early waits on the phone and takes over on its
effective date. An edition past the end date on its cover is flagged, even offline. Turn the automatic
update off under Downloads & history, where you can also see what's stored, remove volumes or saved
charts, and clear the airport search history.

Always check the result against the chart. You are responsible for the altitudes you fly.

## Install

Download the APK from [Releases](https://github.com/Unpiloted0852/Frostline/releases/latest).
The app checks for new versions itself (button in the top bar).

## Web version (iPhone and any browser)

`web/` is a web page with the same calculator (FIH table, ICAO formula, CENOR) and the FAA approach
corrections: pick an airport and an approach, enter the DA/MDA from the chart, and get every coded
altitude and MSA with the Table 4.4 decision, the corrected value and the ATC call. It reads the
altitudes from the FAA's coded data (CIFP) rather than from the chart, and opens the chart itself from
the FAA's site instead of drawing on it. CENOR approach charts are not included (copyright). It can be
added to the home screen and works offline once loaded. METARs come from the National Weather Service
API (api.weather.gov), US stations only.

The `Web` workflow rebuilds the FAA data every day (`tools/build-data.mjs`) and publishes the page on
GitHub Pages from `main`. Test the engine with `node --test web/test/engine.test.mjs`.

## Build

```
./gradlew :core:test          # engine, rules and chart reading against real FAA charts
./gradlew :app:assembleDebug
```

`core` is plain Kotlin (engine, CIFP parser, Table 4.4 rules, chart reader, label layout) and is
tested on the desktop with Apache PDFBox; `app` is the Compose UI with PDFBox-Android, PdfRenderer and
ML Kit text recognition.

Data: FAA CIFP and d-TPP (public domain). 14 CFR 95 Subpart B mountainous areas. CENOR FLIP charts are
downloaded by the app from the German Military AIS onto your phone; they are subject to the CENOR
nations' copyright and are not part of this repository. METARs from the Aviation Weather Center (aviationweather.gov).
