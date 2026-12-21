# Seatback

A seat-back flight map for Android TV / Google TV. Press the **green button** on the remote, from any app
(Netflix or live TV included), and a card with the flight you're following appears in the corner of the screen,
like the map on an in-flight entertainment screen. Press it again to hide it.

![In flight](docs/in-flight.png)

Built for the family to follow someone's flights home from the living room TV, without picking up a phone.

## What the card shows

The map has the current leg's great-circle route, the path actually flown, and the plane at its live position
pointing along its real heading, over offline country outlines with the nearest cities labelled. Under it are
height, ground speed, km to go, time left, landing time and arrival at the final stop. A tag says how late or
early the leg is running (red from 45 minutes late, or when cancelled or diverted), and a changed time shows the
original next to it ("Lands (was 20:40)"). A strip along the bottom has every stop on the trip and fills in as
each leg is flown. All times are in the TV's own time zone.

Before take-off it counts down to departure. Between legs it shows the stop and the next departure.

![Before departure](docs/before-departure.png)

## Accuracy

Flightradar24's public feed (the one its website uses) gives the live position and the whole flown trail. When
it has no recent fix, the open ADS-B feeds [adsb.lol](https://adsb.lol) and [adsb.fi](https://adsb.fi) are asked
by callsign.

Between reports the plane is moved on every second from its last report, along its heading at its last ground
speed, so it glides instead of jumping. Over deserts and oceans with no receivers, after two minutes without a
report it's carried along the great circle to the destination at its last speed, stopping 20 km short until the
next report, and the card says it's an estimate and for how long.

The feeds are polled every 15 seconds while the plane is in the air and the card is up, every minute otherwise,
and not at all while the card is hidden.

## Trips

Open Seatback from the TV's apps and type the flight numbers with the date each one leaves (its own local
date), and optionally where the trip ends:

```
ET729 21/12/2026, ET823 22/12/2026 to GBE
```

One flight number often makes several stops (ET729 is Manchester - Geneva - Addis Ababa), so the legs are
worked out from the schedule: every leg of those flights on those dates, chained where one lands and the next
leaves, up to the final airport. Without "to", the chain stops before a leg that would go back somewhere
already visited.

The green button works only while a trip is set, and hands itself back to the TV 6 hours after the last leg
lands. The rest of the time the button does whatever it normally does.

## How it gets the green button

Android TV has no API for an app to hear a remote key while another app is in front, and no picture-in-picture
on many TVs. Seatback uses an accessibility service that filters key events for the green key only, and draws
the card as an accessibility overlay that takes no focus or touches, so the remote keeps working the programme
underneath. The card is plain `Canvas` drawing, with no WebView and no map SDK. The whole app is about 160 KB.

## Install

```sh
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
# switch on the key listener (keep any services already in the list, separated by ':')
adb shell settings put secure enabled_accessibility_services io.github.rsnevan.seatback/io.github.rsnevan.seatback.Keys
adb shell settings put secure accessibility_enabled 1
```

Or switch it on in Settings, Accessibility on the TV.

Keys sent over ADB skip accessibility services, so for testing from a computer:

```sh
adb shell am broadcast -a io.github.rsnevan.seatback.CARD                         # show / hide
adb shell am broadcast -a io.github.rsnevan.seatback.CARD --ez snap true          # save a PNG of the card
adb shell am broadcast -a io.github.rsnevan.seatback.CARD --es trip "'ET729 21/12/2026 to ADD'"
adb pull /sdcard/Android/data/io.github.rsnevan.seatback/files/flight.png
```

These broadcasts need the DUMP permission, which only the ADB shell and the system hold.

## Code

| File | |
|---|---|
| `Trip.java` | Reads the trip, finds and chains the legs, polls the flight feeds |
| `Card.java` | The overlay window and its drawing: map projection, route, trail, plane, dead reckoning |
| `Keys.java` | The accessibility service: green key, ADB test broadcasts |
| `SetupActivity.java` | The launcher screen for typing a trip |
| `tools/` | Build the map assets from Natural Earth |

## Data

Country outlines and city names are from [Natural Earth](https://www.naturalearthdata.com) (public domain),
1:50m, simplified by `tools/make_map.py` and `tools/make_places.py`. Flight data is from Flightradar24's public
web feed and the adsb.lol and adsb.fi APIs. Their terms apply to that data. Seatback is a personal project with
no link to any of them, and Flightradar24's feed isn't an official API, so it may change.

## Licence

MIT
