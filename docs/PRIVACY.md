# Origami privacy policy

Origami is a home screen launcher for Samsung Galaxy Z Fold phones, based on the open-source
Lawnchair launcher and AOSP Launcher3.

**Origami collects nothing.** It has no accounts of its own, no analytics, no advertising, no
tracking and no crash reporting that runs by itself. Your settings, layout, Glance and feed
choices, and anything you type into it stay on your phone. The developer receives no data from
the app.

## What goes over the network, and why

Origami only talks to the services below, and only for the features you turn on. Each request
goes straight from your phone to that service; nothing passes through a server run by Origami.
Those services' own privacy policies apply to what they receive (usually your IP address and the
request itself).

| Feature | Service | What is sent |
|---|---|---|
| Weather and rain in Glance | Open-Meteo (api.open-meteo.com) | Your location (latitude and longitude) |
| UK weather warnings (if on) | Met Office (metoffice.gov.uk) | The warnings region you picked |
| Built-in feed and Glance news | Google News RSS and the RSS feeds you pick (BBC and others) | The feed address and your topics or region |
| Sports and F1 in Glance and the feed (if on) | ESPN's public scores API, the Jolpica F1 API (api.jolpi.ca), formula1.com | The teams, leagues or series you follow |
| Leave by (if on) | OpenStreetMap Nominatim (place search) and OSRM (driving times) | The addresses you enter and your location |
| Octopus Energy in Glance (if on) | Octopus Energy's API | The API key and account details you enter |
| Home Assistant (if on) | Your own Home Assistant server | The address and token you enter; data goes to your server only |
| Google Home now playing (if on) | Google (sign-in page and Google Home) | Your Google sign-in, made on Google's own page |
| Google Cast now playing (if on) | Devices on your local network | Discovery of Cast devices on your Wi-Fi; nothing leaves your network |
| Search suggestions (optional) | The web search provider you pick (Google by default) | What you type in the search bar, while suggestions are on |
| Live information (on by default; Settings → General) | Lawnchair (lawnchair.app) | A request for Lawnchair's public announcements and default feature flags file; nothing about you is sent beyond the request itself |
| Updates | GitHub (api.github.com, github.com) | A check for the latest Origami build, and its download |
| Fonts (if you pick a downloadable font) | Google Play services font provider | The font name |
| Crash report upload (only if you tap Upload) | katb.in | The crash report, to make a shareable link |

Location is used only for weather, rain and Leave by, and only with your permission. Notification
access, if you grant it, is used on the phone to show media and notification cards; it is not
sent anywhere.

## Your control

Every feature above can be turned off in Settings. Uninstalling Origami, or clearing its storage,
deletes everything it stored. Backups you create are files you keep; Origami does not upload them.

## Contact

Questions: open an issue at https://github.com/dawnofwar911/fold-launcher/issues.
