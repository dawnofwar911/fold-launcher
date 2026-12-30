# Layout files for Settings → Backup & restore → Import layout

`oneui-cover-example.json` is an example Samsung One UI Home (Z Fold8 Ultra cover screen), transcribed
from screenshots, since One UI's layout database can't be read by other apps.

Copy the file to the phone, then Origami Settings → Backup & restore → Import layout.
Apps are matched by package (`pkgHint`) and then by label, so unknown packages are fine.
Items marked `"confidence":"low"` are guesses (mostly widget providers).

Format: `{"display":"cover|inner","grid":{"cols":5,"rows":7},"hotseat":[{"label":..,"pkgHint":..}],
"pages":[{"items":[{"type":"app|folder|widget|glance","x":..,"y":..,"w":..,"h":..,"label":..,
"pkgHint":..,"apps":[{"label":..,"pkgHint":..,"profile":"work"}],"widgetProviderHint":..,
"widgetAppLabel":..,"widgetKind":"clock|alarm|weather|photos|countdown"}]}]}`
