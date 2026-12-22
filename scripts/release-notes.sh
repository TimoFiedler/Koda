#!/bin/sh
# version        gibt den versionName aus
# notes <apk>    gibt den Text für den Release aus, FIXED_KEY=true heißt: mit festem Schlüssel signiert
set -e
root="$(dirname "$0")/.."
version=$(sed -n 's/^ *versionName = "\(.*\)"$/\1/p' "$root/app/build.gradle.kts")
[ -n "$version" ] || { echo "versionName nicht gefunden" >&2; exit 1; }

case "$1" in
version)
    echo "$version"
    ;;
notes)
    changes=$(awk -v v="$version" '/^## /{ found = ($2 == v); next } found' "$root/CHANGELOG.md")
    [ -n "$changes" ] || { echo "Kein Abschnitt für $version im CHANGELOG" >&2; exit 1; }
    readme="https://github.com/TimoFiedler/Koda/blob/main/README.md#updates-und-signatur"
    echo "## ⚠️ Vor dem Installieren lesen"
    if [ "$FIXED_KEY" = "true" ]; then
        echo "Beim Umstieg von einer Version ohne festen Signaturschlüssel muss die alte App deinstalliert werden, und dabei löscht Android **alle Fahrten**. Vorher sichern: [Anleitung]($readme). Zwischen Versionen mit festem Schlüssel geht das Update einfach darüber."
    else
        echo "Dieses APK hat **keine feste Signatur** und lässt sich nicht über eine andere Version installieren. Beim Deinstallieren der alten App löscht Android **alle Fahrten**. Vorher sichern: [Anleitung]($readme)."
    fi
    echo
    echo "$changes"
    echo
    echo "SHA-256: \`$(sha256sum "$2" | cut -d' ' -f1)\`"
    ;;
*)
    echo "Aufruf: $0 version | notes <apk>" >&2
    exit 1
    ;;
esac
