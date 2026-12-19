#!/data/data/com.termux/files/usr/bin/bash
set -e

export DEBIAN_FRONTEND=noninteractive
DPKG_OPTS=(-o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold)

echo "[1/3] Ensuring Rust & binutils are installed..."
if ! command -v rustc >/dev/null 2>&1; then
    apt-get update -y || true
    apt-get install -y "${DPKG_OPTS[@]}" rust binutils
fi

echo "[2/3] Building cryptg wheel with verbose output (timeout 600s)..."
mkdir -p ~/cryptg_whl
timeout 600 pip wheel -v --no-cache-dir --timeout 30 -w ~/cryptg_whl cryptg

echo "[3/3] Installing built cryptg wheel..."
pip install --no-deps --force-reinstall ~/cryptg_whl/cryptg*.whl
python -c "import cryptg; print('CRYPTG_OK')"
