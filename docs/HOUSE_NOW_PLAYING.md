# House Now Playing

Enhanced Glance's Now Playing card shows what this phone plays. With **Include other devices at home**
on, it also shows up to three cards for other devices in the house, under the phone's own card:
the track (or app) as the headline, "artist · on Kitchen Home Hub" under it, the artwork, and
Play/Pause and Next buttons when the device supports them.

Settings → Enhanced Glance → What to show → Now Playing:

| Setting | Default | What it does |
| --- | --- | --- |
| Include other devices at home | On | Master switch for every house card |
| Google Cast devices (on Wi-Fi) | On | Nest speakers and displays, Chromecast, Google TV and TVs with Chromecast built in, speaker groups. No setup, no sign-in |
| Home Assistant | On | `media_player` entities from Home Assistant. Only does something once a Home Assistant URL and long-lived token are entered in the Home Assistant section |
| Devices to ignore | Any Yoto | Lists devices from both sources; ticked ones never get a card. Anything named Yoto is ticked until you untick it |
| Allow Nearby devices | Shown only when missing | Android 17 asks apps for "Nearby devices" before they can reach devices on the Wi-Fi |

## Google Cast (primary source)

Code: `lawnchair/src/app/lawnchair/smartspace/glance/GlanceCast.kt`,
`googlehome/CastChannel.kt`, `googlehome/CastDiscovery.kt` (`discoverServices`).

1. **Discovery.** `NsdManager` browses `_googlecast._tcp` for 3 s and resolves each receiver: TXT
   `id` (stable id), `fn` (name from the Google Home app), `md` (model; `Google Cast Group` for a
   speaker group), `cd` (cloud id), plus its LAN address and port (8009 for a device, another port
   for a group). Repeated every 5 min while the home screen is visible; when nothing answers
   (mDNS blocked, other network) it backs off from 30 s to 10 min. A receiver missing from three
   rounds in a row is dropped.
2. **Names.** If the Google Home speaker sign-in has a cached home graph, its name for the
   receiver's `cd` wins; otherwise the mDNS `fn` name. No sign-in is needed.
3. **Connection.** One Cast v2 connection per receiver: TLS (self-signed certificate accepted only
   for private/link-local addresses), 4-byte big-endian length + `CastMessage` protobuf, encoded
   by hand (no protobuf dependency). `CONNECT` + `GET_STATUS` to `receiver-0`
   (`urn:x-cast:com.google.cast.receiver`); for the running app (not the idle backdrop) that has
   the media namespace, `CONNECT` to its `transportId` and `GET_STATUS` on
   `urn:x-cast:com.google.cast.media`. After that the receiver pushes receiver and media status as
   they change. Heartbeat: PING every 5 s, PONG to the receiver's PINGs, reconnect after 20 s of
   silence.
4. **Lifetime.** Sockets are open only while the home screen is visible and close within about a
   second of it hiding. A dropped connection retries after 5 s, doubling up to 2 min (reset after
   a connection that lasted 30 s). Cards kept while hidden are forgotten after 10 min away.
5. **Cards.** `PLAYING`/`BUFFERING` always; `PAUSED` for 10 min after the pause; `IDLE` never.
   Metadata: `title` (or `seriesTitle`), `artist` / `albumArtist` / `seriesTitle` / `subtitle`,
   first `images[].url` (https only, through `GlanceImages`). An app without the media namespace
   (Netflix on a TV, sometimes) shows its `displayName` ("Netflix · on Living Room TV") when it
   has a `statusText`. Tapping a card opens the Google Home app.
6. **Buttons.** Play/Pause: `PLAY` / `PAUSE` with `mediaSessionId` to the transport; Pause shows
   only when `supportedMediaCommands & 1`. Next: `QUEUE_UPDATE` with `jump: 1` (what pychromecast
   and Home Assistant send), shown only when `supportedMediaCommands & 64` (QUEUE_NEXT). A press
   that can't be sent shows "Couldn't reach that device".

## Dedupe

- A speaker group and its members playing the same title/artist: the group's card wins. Members
  showing only the app's name while a group plays that app are dropped.
- The phone's own media session wins: a house card with the same title (and compatible artist)
  as the phone's is dropped.
- Cast beats Home Assistant: a Home Assistant player with the same device name (after
  `deviceKey` normalisation, e.g. "Living Room TV 3") or the same title as a Cast card is dropped.
- At most three house cards in all, Cast first, playing before paused, most recent first.

## Home Assistant (optional)

`GlanceHomeAssistant.kt`: polls `/api/template` (falls back to `/api/states`) every 15 s while the
home screen is visible, backing off when idle or unreachable; `media_player` services for the
buttons. See the Home Assistant section in Enhanced Glance settings for URL and token.

## Failure behaviour

Everything fails quietly and logs under `FoldGlance` (no tokens or addresses in logs): no
permission, no receivers, TLS/handshake errors, malformed messages and refused buttons all
leave the phone's own card untouched and simply show fewer house cards. Same on the inner and
cover screens: the cards come from one shared source.
