# At a Glance cards API

Fold Launcher lets other apps put their own cards on At a Glance: "Bins out tonight",
"Washing machine done", "Front door unlocked". A card is added or replaced with one broadcast
and removed with another. Cards are kept across restarts until they expire or are removed.

Turn **Settings → At a Glance → Cards from other apps** on (it is on by default) to show them.

## Broadcasts

Send them to the package `dev.dawnofwar911.foldlauncher`.

### Post (add or replace) a card

Action: `dev.dawnofwar911.foldlauncher.action.GLANCE_POST`

| Extra | Type | Needed | Meaning |
|---|---|---|---|
| `id` | string | yes | Your name for the card. Posting the same `id` again replaces it. Up to 64 characters. |
| `title` | string | yes | The card's main line. Up to 60 characters. |
| `subtitle` | string | no | A second line. Up to 80 characters. |
| `icon` | string | no | One of `info` (default), `event`, `timer`, `flight`, `parcel`, `alarm`, `headphones`, `ticket`, `home`, `bell`. |
| `priority` | string | no | `low`, `normal` (default) or `high`. See below. |
| `expires_in_s` | number or string | no | Seconds until the card goes by itself (1 s to 7 days). Without it the card stays until removed. |
| `tap_uri` | string | no | A link opened on tap (`https://…`, `geo:…`, `homeassistant://navigate/…`). `intent:`, `content:`, `file:` links, and links into Fold Launcher itself, are ignored. |
| `key` | string | see below | Your key from settings, for apps without the permission. |

Priority decides where the card sits among the launcher's own:

| Priority | Score | Sits |
|---|---|---|
| `low` | 2 | With now playing; in front only when nothing else is on. |
| `normal` | 6 | Above parcels and upcoming events, below an event starting soon. |
| `high` | 10.3 | In front of almost everything, boarding passes (10.2) included; only running timers (10.5) and the torch (11) beat it. |

At most 10 posted cards are kept; posting an 11th drops the oldest.

### Remove a card

Action: `dev.dawnofwar911.foldlauncher.action.GLANCE_REMOVE`, extra `id` (and `key`, as for posting).

## Who may post

Two receivers take these broadcasts; a broadcast is accepted when either lets it in.

1. **Apps holding the permission** `dev.dawnofwar911.foldlauncher.permission.POST_GLANCE`.
   It is a *dangerous* permission: an app has to list it in its own manifest
   (`<uses-permission android:name="dev.dawnofwar911.foldlauncher.permission.POST_GLANCE" />`),
   ask for it at runtime, and the user has to say yes. Apps that don't hold it are refused by
   Android before the launcher sees the broadcast. If the app was installed before Fold Launcher,
   reinstall it so Android knows the permission exists.

2. **Apps sending your key**, once **Allow apps to post to At a Glance** is on
   (Settings → At a Glance → Cards from other apps). Copy the key from the same screen and add it
   as the `key` extra. Make a new key there at any time; the old one stops working at once.
   On Android 14+ you can also list trusted package names; a broadcast from one of them is
   accepted without the key, but only if that app shares its identity with the broadcast
   (`BroadcastOptions.setShareIdentityEnabled(true)`), which most apps, including Tasker and
   Home Assistant, don't do.

**Why the key exists.** Tasker and the Home Assistant companion app send broadcasts as
themselves, and an app can only hold a permission it declared in its own manifest when it was
built. Neither declares Fold Launcher's permission, so neither can ever be granted it, and
Android doesn't tell the launcher who sent a broadcast unless the sender opts in (Home Assistant
calls a plain `context.sendBroadcast(intent)`). The key is what actually works for them: it is
off by default, only you can turn it on, and only someone with the key can post.

## Tasker

Task → **Action → System → Send Intent**:

- Action: `dev.dawnofwar911.foldlauncher.action.GLANCE_POST`
- Extra: `id:bins`
- Extra: `title:Bins out tonight`
- Extra: `key:<your key>`
- Package: `dev.dawnofwar911.foldlauncher`
- Target: **Broadcast Receiver**

Send Intent has three Extra fields. For more extras (`subtitle`, `priority`, `expires_in_s`)
use a **Code → Run Shell** action instead (no root needed; it should run as Tasker, which is
what the key is for):

```
am broadcast -p dev.dawnofwar911.foldlauncher \
  -a dev.dawnofwar911.foldlauncher.action.GLANCE_POST \
  --es id bins --es title "Bins out tonight" --es subtitle "Green bin" \
  --es priority high --es expires_in_s 43200 --es key <your key>
```

To remove it: Send Intent with action `dev.dawnofwar911.foldlauncher.action.GLANCE_REMOVE`,
extras `id:bins` and `key:<your key>`.

## Home Assistant

The Android companion app's `command_broadcast_intent` notification command sends a broadcast to
any app ([docs](https://companion.home-assistant.io/docs/notifications/notification-commands/#broadcast-intent)).
Extras go in `intent_extras` as `name:value` pairs split by commas. Text with commas, colons or
semicolons must be URL-encoded with the `:urlencoded` type (Jinja's `urlencode` filter does it).

```yaml
automation:
  - alias: Bins card on At a Glance
    triggers:
      - trigger: time
        at: "19:00:00"
    conditions:
      - condition: time
        weekday: [tue]
    actions:
      - action: notify.mobile_app_<your_device_id>
        data:
          message: command_broadcast_intent
          data:
            intent_package_name: dev.dawnofwar911.foldlauncher
            intent_action: dev.dawnofwar911.foldlauncher.action.GLANCE_POST
            intent_extras: >-
              id:bins,title:Bins out tonight,subtitle:Green bin,icon:home,priority:high,expires_in_s:43200,key:<your key>
```

A title from a template, with any punctuation in it:

```yaml
            intent_extras: >-
              id:washer,title:{{ ("Washer done: " ~ states('sensor.washer_program')) | urlencode }}:urlencoded,key:<your key>
```

Opening a dashboard on tap (`tap_uri` has a colon, so it is URL-encoded too):

```yaml
            intent_extras: >-
              id:door,title:Front door unlocked,icon:home,tap_uri:{{ 'homeassistant://navigate/lovelace/doors' | urlencode }}:urlencoded,key:<your key>
```

Removing it:

```yaml
      - action: notify.mobile_app_<your_device_id>
        data:
          message: command_broadcast_intent
          data:
            intent_package_name: dev.dawnofwar911.foldlauncher
            intent_action: dev.dawnofwar911.foldlauncher.action.GLANCE_REMOVE
            intent_extras: "id:bins,key:<your key>"
```

Home Assistant turns `43200` into a number; the launcher accepts numbers and text for
`expires_in_s` alike.

## adb (testing)

```
adb shell am broadcast -p dev.dawnofwar911.foldlauncher \
  -a dev.dawnofwar911.foldlauncher.action.GLANCE_POST \
  --es id test --es title "Hello from adb" --es key <your key>
```
