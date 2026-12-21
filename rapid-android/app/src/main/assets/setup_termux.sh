#!/data/data/com.termux/files/usr/bin/bash
set -e

export DEBIAN_FRONTEND=noninteractive
DPKG_OPTS=(-o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold)

echo "[1/5] Selecting reliable Termux mirror & updating package index..."
MWT_MIRROR="/data/data/com.termux/files/usr/etc/termux/mirrors/north_america/mirror.mwt.me"
CHOSEN_MIRRORS="/data/data/com.termux/files/usr/etc/termux/chosen_mirrors"
if [ -f "$MWT_MIRROR" ]; then
    ln -sf "$MWT_MIRROR" "$CHOSEN_MIRRORS"
fi
pkg update -y || apt-get update -y

echo "[2/5] Updating core C++/media libraries (libc++, libplacebo, libjxl)..."
dpkg --force-confdef --force-confold --configure -a || true
apt-get install -y "${DPKG_OPTS[@]}" libc++ libplacebo libjxl
apt-get upgrade -y "${DPKG_OPTS[@]}"
dpkg --force-confdef --force-confold --configure -a || true

echo "[3/5] Installing Python, FFmpeg, Aria2, and cryptography..."
apt-get install -y "${DPKG_OPTS[@]}" python ffmpeg aria2 python-cryptography
pip install -U --prefer-binary telethon yt-dlp

echo "[4/5] Checking optional cryptg fast-upload accelerator..."
if python -c "import cryptg" >/dev/null 2>&1; then
    echo "cryptg is already installed and active."
elif curl -fsSL "https://raw.githubusercontent.com/heetjada/linktovid/main/cryptg-0.6.1-cp314-cp314-android_24_arm64_v8a.whl" -o $HOME/cryptg-0.6.1-cp314-cp314-android_24_arm64_v8a.whl 2>/dev/null && pip install --no-deps --force-reinstall $HOME/cryptg-0.6.1-cp314-cp314-android_24_arm64_v8a.whl >/dev/null 2>&1; then
    rm -f $HOME/cryptg-0.6.1-cp314-cp314-android_24_arm64_v8a.whl
    echo "Installed prebuilt cryptg wheel in ~1s."
else
    rm -f $HOME/cryptg-0.6.1-cp314-cp314-android_24_arm64_v8a.whl 2>/dev/null || true
    echo "Skipping source build of cryptg during setup (avoids Termux Python 3.14 hang)."
    echo "Optional later: run 'bash ~/install_cryptg.sh' with verbose output."
fi

echo "[5/5] Enabling Termux external apps & downloading bot script..."
mkdir -p ~/.termux ~/.linktovid
PROPS="$HOME/.termux/termux"
PROPS="${PROPS}.properties"
grep -q 'allow-external-apps=true' "$PROPS" 2>/dev/null || echo 'allow-external-apps=true' >> "$PROPS"
termux-reload-settings || true

BOT_URL="${1:-https://raw.githubusercontent.com/heetjada/linktovid/main/linktovid_bot.py}"
if curl -fsSL "$BOT_URL" -o ~/linktovid_bot.py; then
    echo "Downloaded latest linktovid_bot.py from GitHub."
else
    echo "Note: Could not fetch bot script from GitHub (use 'Install Offline Bot Script' in Linktovid Rapid)."
fi

curl -fsSL "https://raw.githubusercontent.com/heetjada/linktovid/main/install_cryptg.sh" -o ~/install_cryptg.sh 2>/dev/null || true

# Prompt user for Termux background & Appear-on-top permissions (prevents Android RUN_COMMAND block)
echo "[Permissions] Opening Termux permission prompts (Allow / Unrestricted)..."
if command -v am >/dev/null 2>&1; then
    if ! am start -a android.settings.action.MANAGE_OVERLAY_PERMISSION -d "package:com.termux" >/dev/null; then
        echo "Note: Open Termux App info -> Display over other apps -> Allow."
    fi
    sleep 2
    if ! am start -a android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS -d "package:com.termux" >/dev/null; then
        echo "Note: Open Termux App info -> Battery -> Unrestricted."
    fi
fi

echo "LINKTOVID_SETUP_OK"
