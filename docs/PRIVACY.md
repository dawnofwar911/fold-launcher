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
| Search suggestions (optional) | The web search provider you pick (Google by default) | What you type in the search bar, while suggestions are on |
| Updates | GitHub (api.github.com, github.com) | A check for the latest Origami build, and its download |
| Fonts (if you pick a downloadable font) | Google Play services font provider | The font name |

Crash reports stay on the phone: the crash notification offers Share and Copy only, and Share
debug logs makes a zip you choose where to send. Origami doesn't use your location. Notification access, if you grant it, is used on the phone to
show the media card in At a Glance; it is not sent anywhere.

At a Glance and the -1 screen can come from the separate Enhanced Glance and Enhanced Feed apps
(or Google's app, or another feed app you pick). Origami reads their cards on the phone; those
apps fetch their own data, and their own privacy policies apply. Cards other apps post to Origami
are passed on, on the phone, to Enhanced Glance.

## Your control

Every feature above can be turned off in Settings. Uninstalling Origami, or clearing its storage,
deletes everything it stored. Backups you create are files you keep; Origami does not upload them.

## Contact

Questions: open an issue at https://github.com/dawnofwar911/origami/issues.

<!-- CI skip test (temporary, not merged) -->
