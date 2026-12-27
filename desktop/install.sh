#!/bin/sh
# Builds Hejje for the desktop and puts it in your home folder, with an entry in the applications menu.
# Nothing outside your home folder is touched. To remove it: ./install.sh --remove (your trips stay).
set -eu
cd "$(dirname "$0")"
data="${XDG_DATA_HOME:-$HOME/.local/share}"
app="$HOME/.local/opt/hejje-desktop"
entry="$data/applications/hejje-desktop.desktop"
if [ "${1:-}" = "--remove" ]; then
    rm -rf "$app"; rm -f "$entry"
    echo "Removed. Your trips are still in $data/hejje-desktop"
    exit 0
fi
./gradlew --quiet createDistributable
new="$app.new"
rm -rf "$new"
mkdir -p "$(dirname "$app")" "$(dirname "$entry")"
cp -r build/compose/binaries/main/app/hejje-desktop "$new"
rm -rf "$app"
mv "$new" "$app"
sed "s|@DIR@|$app|g" packaging/hejje-desktop.desktop > "$entry"
echo "Installed. Start Hejje from the applications menu, or with $app/bin/hejje-desktop"
