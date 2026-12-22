import argparse
import datetime
import json
import os
import re
import shutil
import subprocess
import sys
import threading
import time
import urllib.parse
import urllib.request
from pathlib import Path

# Default fallback credentials (used only if ~/.linktovid/bots.json is not provided)
DEFAULT_API_ID = 33243174
DEFAULT_API_HASH = "140968e2acab6488b3b4f9f42d74e2bc"
DEFAULT_BOT_TOKEN = "9298522690:AAFLX3vgdJuRXqBcQJW5m_aTVs1Zu98KplU"
DEFAULT_BACKUP_CHANNEL_ID = -1005856573940
DEFAULT_BACKUP_CHANNEL_LINK = "https://t.me/+0shfj5Rk8vVjYWVl"

LINKTOVID_DIR = Path.home() / ".linktovid"
BOTS_CONFIG_PATH = LINKTOVID_DIR / "bots.json"
URL_REGEX = re.compile(r"https?://[^\s<>\"]+", re.IGNORECASE)


def load_bot_config(bot_id: str | None) -> dict:
    """Load credentials & power settings for the selected or default bot ID (1..5)."""
    if BOTS_CONFIG_PATH.exists():
        try:
            data = json.loads(BOTS_CONFIG_PATH.read_text(encoding="utf-8"))
            bots = data.get("bots", [])
            target_id = str(bot_id) if bot_id else str(data.get("defaultBotId") or "")
            if target_id:
                for b in bots:
                    if str(b.get("id")) == target_id:
                        return b
            if bots:
                return bots[0]
        except Exception as exc:
            print(f"Warning: failed to read {BOTS_CONFIG_PATH}: {exc}")

    return {
        "id": bot_id or "1",
        "name": "Linktovid",
        "apiId": DEFAULT_API_ID,
        "apiHash": DEFAULT_API_HASH,
        "botToken": DEFAULT_BOT_TOKEN,
        "backupChannelId": str(DEFAULT_BACKUP_CHANNEL_ID),
        "backupChannelLink": DEFAULT_BACKUP_CHANNEL_LINK,
        "targetChatId": "",
        "powerMode": "AUTO_OFF_3M",
        "scheduleStart": "08:00",
        "scheduleEnd": "23:00",
        "largeFileMode": "SPLIT",
    }


def _parse_time_str(val: str) -> datetime.time:
    s = val.strip().upper()
    for fmt in ("%I:%M %p", "%I:%M%p", "%H:%M"):
        try:
            return datetime.datetime.strptime(s, fmt).time()
        except ValueError:
            continue
    sh, sm = [int(x) for x in s.split(":")[:2]]
    return datetime.time(sh, sm)


def is_within_schedule(start_str: str, end_str: str, days: list[str] | None = None) -> bool:
    """Check if current local day & time are inside the schedule, supporting AM/PM and overnight windows."""
    try:
        now_dt = datetime.datetime.now()
        if days:
            today_code = now_dt.strftime("%a").upper()[:3]
            norm_days = {str(d).strip().upper()[:3] for d in days if str(d).strip()}
            if norm_days and today_code not in norm_days:
                return False
        now = now_dt.time()
        start_t = _parse_time_str(start_str)
        end_t = _parse_time_str(end_str)
        if start_t <= end_t:
            return start_t <= now <= end_t
        return now >= start_t or now <= end_t
    except Exception:
        return True


def is_pid_alive(pid_path: Path) -> bool:
    if not pid_path.exists():
        return False
    try:
        pid = int(pid_path.read_text(encoding="utf-8").strip())
        os.kill(pid, 0)
        return True
    except Exception:
        return False


def bot_api_call(token: str, method: str, params: dict | None = None, timeout: int = 60) -> dict:
    url = f"https://api.telegram.org/bot{token}/{method}"
    if params:
        url += "?" + urllib.parse.urlencode(params)
    req = urllib.request.Request(url)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def run_sleep_watcher(bot_id_arg: str | None):
    """Ultra-lightweight Sleep/Wake watcher (~15 MB RAM; does not import Telethon or yt-dlp)."""
    LINKTOVID_DIR.mkdir(parents=True, exist_ok=True)
    cfg = load_bot_config(bot_id_arg)
    bot_id = str(cfg.get("id") or bot_id_arg or "1")
    token = str(cfg.get("botToken") or DEFAULT_BOT_TOKEN).strip()
    power_mode = str(cfg.get("powerMode") or "ALWAYS_ON")
    sched_start = str(cfg.get("scheduleStart") or "08:00")
    sched_end = str(cfg.get("scheduleEnd") or "23:00")
    bot_name = str(cfg.get("name") or f"Bot {bot_id}")

    sleep_pid = LINKTOVID_DIR / f"sleep_{bot_id}.pid"
    bot_pid = LINKTOVID_DIR / f"bot_{bot_id}.pid"
    queue_file = LINKTOVID_DIR / f"queue_bot_{bot_id}.jsonl"
    if sleep_pid.exists():
        try:
            old_p = int(sleep_pid.read_text(encoding="utf-8").strip())
            if old_p != os.getpid():
                os.kill(old_p, 9)
        except Exception:
            pass
    sleep_pid.write_text(str(os.getpid()), encoding="utf-8")

    if shutil.which("termux-wake-lock"):
        try:
            subprocess.Popen(["termux-wake-lock"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        except Exception:
            pass
    sched_days = cfg.get("scheduleDays") or []
    print(f"[{bot_name}] Sleep/Wake watcher active (mode={power_mode}, schedule={sched_start}-{sched_end}, days={sched_days})")
    offset = 0
    try:
        # Flush old updates on boot so stale messages aren't re-processed
        try:
            init = bot_api_call(token, "getUpdates", {"timeout": 0}, timeout=15)
            res = init.get("result") or []
            if res:
                offset = res[-1]["update_id"] + 1
        except Exception:
            pass

        while True:
            # Reload config periodically so schedule/mode edits take effect without restart
            cfg = load_bot_config(bot_id)
            power_mode = str(cfg.get("powerMode") or power_mode)
            sched_start = str(cfg.get("scheduleStart") or sched_start)
            sched_end = str(cfg.get("scheduleEnd") or sched_end)
            sched_days = cfg.get("scheduleDays") or []

            if power_mode == "SCHEDULED" and not is_within_schedule(sched_start, sched_end, sched_days):
                time.sleep(30)
                continue

            # While full bot is awake and running Telethon, don't compete on getUpdates
            if is_pid_alive(bot_pid):
                time.sleep(5)
                continue

            try:
                data = bot_api_call(token, "getUpdates", {"offset": offset, "timeout": 50}, timeout=60)
                updates = data.get("result") or []
                if updates:
                    wake_needed = False
                    for upd in updates:
                        offset = max(offset, upd["update_id"] + 1)
                        msg = upd.get("message") or {}
                        chat_id = msg.get("chat", {}).get("id")
                        text = (msg.get("text") or "").strip()
                        if not chat_id:
                            continue
                        if text.startswith("/id"):
                            try:
                                bot_api_call(token, "sendMessage", {"chat_id": chat_id, "text": f"Your Chat ID: {chat_id}"}, timeout=15)
                            except Exception:
                                pass
                            continue
                        m = URL_REGEX.search(text)
                        if m:
                            url = re.sub(r"^https?", lambda g: g.group(0).lower(), m.group(0).rstrip(".,;)>\"'"))
                            with open(queue_file, "a", encoding="utf-8") as qf:
                                qf.write(json.dumps({"url": url, "title": "", "chat_id": chat_id}) + "\n")
                            wake_needed = True
                            try:
                                bot_api_call(token, "sendMessage", {"chat_id": chat_id, "text": "Waking up bot to process your link..."}, timeout=15)
                            except Exception:
                                pass
                        else:
                            wake_needed = True

                    if wake_needed and not is_pid_alive(bot_pid):
                        subprocess.Popen(
                            [sys.executable, str(Path(__file__).resolve()), "--bot-id", bot_id],
                            stdout=open(LINKTOVID_DIR / f"bot_{bot_id}.log", "a", encoding="utf-8"),
                            stderr=subprocess.STDOUT,
                        )
                        time.sleep(3)
            except Exception as exc:
                print(f"Watcher poll retry: {exc}")
                time.sleep(5)
    finally:
        try:
            sleep_pid.unlink(missing_ok=True)
        except Exception:
            pass


if "--watch" in sys.argv:
    _p = argparse.ArgumentParser(add_help=False)
    _p.add_argument("--bot-id", default=None)
    _args, _ = _p.parse_known_args()
    run_sleep_watcher(_args.bot_id)
    sys.exit(0)


# Heavy imports are loaded ONLY when the bot is awake and processing!
import asyncio
import hashlib
import shutil
from urllib.parse import urlparse, unquote

from telethon import Button, TelegramClient, events
from telethon.errors import FloodWaitError
from telethon.sessions import MemorySession
from telethon.tl.functions.upload import SaveBigFilePartRequest
from telethon.tl.types import DocumentAttributeVideo, InputFileBig
import yt_dlp

MAX_VIDEO_BYTES = 3 * 1024 * 1024 * 1024  # 3 GB input limit
MAX_TELEGRAM_BYTES = 1950 * 1024 * 1024  # 1.95 GB Telegram upload limit
EDIT_INTERVAL_SEC = 10.0  # Safe interval to avoid Telegram FloodWaitError
IDLE_TIMEOUT_SEC = 180  # Auto-turn off / return to sleep after 3 minutes of inactivity
BROWSER_UA = (
    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
)
DIRECT_VIDEO_EXTS = (".mp4", ".mkv", ".mov", ".webm", ".m4v")

parser = argparse.ArgumentParser(description="Linktovid Multi-Bot Termux Runner")
parser.add_argument("--bot-id", default=None, help="Bot slot ID (1 to 5); defaults to defaultBotId")
args, _ = parser.parse_known_args()

CFG = load_bot_config(args.bot_id)
BOT_ID = str(CFG.get("id") or args.bot_id or "1")
API_ID = int(CFG.get("apiId") or DEFAULT_API_ID)
API_HASH = str(CFG.get("apiHash") or DEFAULT_API_HASH).strip()
BOT_TOKEN = str(CFG.get("botToken") or DEFAULT_BOT_TOKEN).strip()
BACKUP_CHANNEL_ID = str(CFG.get("backupChannelId") or (str(DEFAULT_BACKUP_CHANNEL_ID) if BOT_TOKEN == DEFAULT_BOT_TOKEN else "")).strip()
BACKUP_CHANNEL_LINK = str(CFG.get("backupChannelLink") or (DEFAULT_BACKUP_CHANNEL_LINK if BOT_TOKEN == DEFAULT_BOT_TOKEN else "")).strip()
TARGET_CHAT_ID = str(CFG.get("targetChatId") or "").strip()
BOT_NAME = str(CFG.get("name") or f"Bot {BOT_ID}").strip()
LARGE_FILE_MODE = str(CFG.get("largeFileMode") or "SPLIT").upper()
LAST_CHAT_FILE = LINKTOVID_DIR / f"last_chat_bot_{BOT_ID}.txt"

LINKTOVID_DIR.mkdir(parents=True, exist_ok=True)
SESSION_PATH = str(LINKTOVID_DIR / f"session_bot_{BOT_ID}")
PID_FILE = LINKTOVID_DIR / f"bot_{BOT_ID}.pid"
QUEUE_FILE = LINKTOVID_DIR / f"queue_bot_{BOT_ID}.jsonl"
PID_FILE.write_text(str(os.getpid()), encoding="utf-8")

last_activity = time.monotonic()
download_lock = asyncio.Lock()
upload_lock = asyncio.Lock()
jobs: dict[int, dict] = {}
pending_titles: dict[int, dict] = {}



def save_last_chat_id(chat_id: int) -> None:
    try:
        LAST_CHAT_FILE.write_text(str(chat_id), encoding="utf-8")
    except Exception:
        pass


def get_default_chat_id() -> str:
    if TARGET_CHAT_ID:
        return TARGET_CHAT_ID
    if LAST_CHAT_FILE.exists():
        val = LAST_CHAT_FILE.read_text(encoding="utf-8").strip()
        if val:
            return val
    return BACKUP_CHANNEL_ID


def split_or_compress_for_telegram(video_path: str, work_dir: str, duration: int, job: dict) -> list[str]:
    """If video > 1.95 GB, either split with -c copy (zero quality loss) or compress."""
    size = os.path.getsize(video_path)
    if size <= MAX_TELEGRAM_BYTES:
        return [video_path]

    if LARGE_FILE_MODE == "COMPRESS" and shutil.which("ffmpeg") and duration > 0:
        out_path = os.path.join(work_dir, "video_compressed.mp4")
        target_total_kbps = max(250, int((1900 * 8192) / duration) - 128)
        cmd = [
            "ffmpeg", "-y", "-i", video_path,
            "-c:v", "libx264", "-preset", "faster", "-b:v", f"{target_total_kbps}k",
            "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", out_path,
        ]
        rc = run_cancellable(cmd, job, timeout=3600)
        if job["cancelled"]:
            raise asyncio.CancelledError()
        if rc == 0 and os.path.exists(out_path) and os.path.getsize(out_path) <= MAX_TELEGRAM_BYTES:
            return [out_path]

    # Default: Instant lossless split into 2 parts using -c copy
    if shutil.which("ffmpeg") and duration > 4:
        mid = duration // 2
        part1 = os.path.join(work_dir, "part1.mp4")
        part2 = os.path.join(work_dir, "part2.mp4")
        c1 = ["ffmpeg", "-y", "-i", video_path, "-t", str(mid), "-c", "copy", "-movflags", "+faststart", part1]
        c2 = ["ffmpeg", "-y", "-ss", str(mid), "-i", video_path, "-c", "copy", "-movflags", "+faststart", part2]
        if run_cancellable(c1, job, timeout=600) == 0 and run_cancellable(c2, job, timeout=600) == 0:
            parts = [pt for pt in (part1, part2) if os.path.exists(pt) and os.path.getsize(pt) > 0]
            if parts:
                return parts
    return [video_path]

recent_urls: dict[tuple[int, str], float] = {}


def is_duplicate_request(chat_id: int, url: str) -> bool:
    now = time.monotonic()
    key = (int(chat_id), url.strip())
    last = recent_urls.get(key)
    if last is not None and (now - last) < 10.0:
        return True
    recent_urls[key] = now
    return False


def touch_activity():
    global last_activity
    last_activity = time.monotonic()


def cancel_button(job_id: int):
    return [Button.inline("❌ Cancel", data=f"cancel:{job_id}".encode())]


_GENERIC_TITLES = {
    "video", "file", "index", "master", "playlist", "stream", "media", "download",
    "720", "720p", "1080", "1080p", "480", "480p", "360", "360p", "240", "240p",
    "1440", "1440p", "2160", "2160p", "4k", "hd", "fhd", "uhd", "sd", "mp4",
}


def detect_auto_title(url: str) -> str:
    """Detect a clean title from a direct video URL filename or fast yt-dlp metadata lookup."""
    try:
        path = unquote(urlparse(url).path or "")
        base = os.path.basename(path.rstrip("/"))
        stem = re.sub(r"\.(mp4|mkv|webm|mov|avi|m4v|ts|vid|flv)$", "", base, flags=re.IGNORECASE)
        cleaned = re.sub(r"[_]+", " ", stem)
        cleaned = re.sub(r"\s+", " ", cleaned).strip(" -._")
        if cleaned:
            low = cleaned.lower()
            is_junk = (
                low in _GENERIC_TITLES
                or len(cleaned) < 3
                or re.fullmatch(r"[0-9]+", cleaned) is not None
                or (re.fullmatch(r"[a-f0-9-]{12,}", low) is not None)
            )
            if not is_junk:
                return cleaned[:120]
    except Exception:
        pass
    # Fallback for non-direct video pages (YouTube, Instagram, etc.)
    if not looks_like_direct_video(url) and shutil.which("yt-dlp"):
        try:
            proc = subprocess.run(
                ["yt-dlp", "--skip-download", "--no-warnings", "--no-playlist", "--print", "%(title)s", url],
                capture_output=True, text=True, timeout=10,
            )
            title = (proc.stdout or "").strip().splitlines()
            if proc.returncode == 0 and title and title[0].strip() and title[0].strip().lower() != "na":
                return title[0].strip()[:120]
        except Exception:
            pass
    return ""


def title_buttons(job_id: int, has_auto: bool = False):
    if has_auto:
        return [
            [Button.inline("✅ Use Auto Title", data=f"autotitle:{job_id}".encode())],
            [
                Button.inline("⏭️ No Title", data=f"notitle:{job_id}".encode()),
                Button.inline("❌ Cancel", data=f"cancel:{job_id}".encode()),
            ],
        ]
    return [[
        Button.inline("⏭️ No Title", data=f"notitle:{job_id}".encode()),
        Button.inline("❌ Cancel", data=f"cancel:{job_id}".encode()),
    ]]


async def safe_edit(msg, text: str, buttons=None) -> None:
    try:
        await msg.edit(text, buttons=buttons)
    except FloodWaitError:
        pass
    except Exception:
        pass


async def safe_delete(msg) -> None:
    try:
        await msg.delete()
    except Exception:
        pass


def run_cancellable(cmd: list[str], job: dict, timeout: int = 1800) -> int:
    proc = subprocess.Popen(
        cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True
    )
    job["proc"] = proc
    try:
        proc.communicate(timeout=timeout)
        return proc.returncode
    finally:
        job["proc"] = None


def probe_video(file_path: str) -> dict:
    if not shutil.which("ffprobe"):
        return {}
    cmd = [
        "ffprobe", "-v", "error", "-select_streams", "v:0",
        "-show_entries", "stream=codec_name,width,height:format=duration",
        "-of", "default=noprint_wrappers=1", file_path,
    ]
    try:
        res = subprocess.run(cmd, capture_output=True, text=True, check=True, timeout=30)
        info = {}
        for line in res.stdout.splitlines():
            if "=" in line:
                k, v = line.split("=", 1)
                info[k.strip()] = v.strip()
        return info
    except Exception:
        return {}


def generate_thumbnail(video_path: str, work_dir: str, duration: int) -> str | None:
    if shutil.which("ffmpeg") is None:
        return None
    thumb_path = os.path.join(work_dir, "thumb.jpg")
    seek_sec = min(5, max(1, duration // 10)) if duration > 2 else 0
    for offset in (seek_sec, 0):
        cmd = [
            "ffmpeg", "-y", "-ss", str(offset), "-i", video_path,
            "-vframes", "1", "-vf", "scale=320:-2", "-q:v", "3", thumb_path,
        ]
        try:
            subprocess.run(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=30)
            if os.path.exists(thumb_path) and os.path.getsize(thumb_path) > 0:
                return thumb_path
        except Exception:
            pass
    return None


def finalize_video_metadata(video_path: str, work_dir: str, job: dict) -> tuple[str, int, int, int, str | None]:
    info = probe_video(video_path)
    vcodec = (info.get("codec_name") or "").lower()
    duration = int(float(info.get("duration", 0) or 0))
    width = int(info.get("width", 0) or 0)
    height = int(info.get("height", 0) or 0)

    if shutil.which("ffmpeg") is not None:
        fast_path = os.path.join(work_dir, "video_ready.mp4")
        remux_ok = False
        if vcodec == "h264" and duration > 0 and width > 0:
            remux_cmd = [
                "ffmpeg", "-y", "-fflags", "+genpts", "-i", video_path,
                "-c", "copy", "-movflags", "+faststart", fast_path,
            ]
            rc = run_cancellable(remux_cmd, job, timeout=600)
            if job["cancelled"]:
                raise asyncio.CancelledError()
            if rc == 0 and os.path.exists(fast_path) and os.path.getsize(fast_path) > 10000:
                info2 = probe_video(fast_path)
                if int(float(info2.get("duration", 0) or 0)) > 0 and int(info2.get("width", 0) or 0) > 0:
                    video_path = fast_path
                    duration = int(float(info2.get("duration", duration) or duration))
                    width = int(info2.get("width", width) or width)
                    height = int(info2.get("height", height) or height)
                    remux_ok = True

        if not remux_ok:
            trans_path = os.path.join(work_dir, "video_h264.mp4")
            trans_cmd = [
                "ffmpeg", "-y", "-fflags", "+genpts", "-i", video_path,
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "22", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", trans_path,
            ]
            rc = run_cancellable(trans_cmd, job, timeout=1800)
            if job["cancelled"]:
                raise asyncio.CancelledError()
            if rc == 0 and os.path.exists(trans_path) and os.path.getsize(trans_path) > 10000:
                video_path = trans_path
                info3 = probe_video(video_path)
                duration = int(float(info3.get("duration", duration) or duration))
                width = int(info3.get("width", width) or width)
                height = int(info3.get("height", height) or height)

    thumb_path = generate_thumbnail(video_path, work_dir, duration)
    return video_path, duration, width, height, thumb_path


async def fast_upload_file(client: TelegramClient, file_path: str, progress_cb, job: dict, workers: int = 5):
    file_size = os.path.getsize(file_path)
    part_size = 512 * 1024
    total_parts = (file_size + part_size - 1) // part_size
    file_id = int.from_bytes(os.urandom(8), "big", signed=True)
    file_name = os.path.basename(file_path)

    if total_parts <= 4 or workers <= 1:
        return await client.upload_file(file_path, part_size_kb=512, progress_callback=progress_cb)

    auth_key = client.session.auth_key
    dc_id = client.session.dc_id
    server_addr = client.session.server_address
    port = client.session.port

    extra_clients = []
    try:
        for _ in range(workers - 1):
            mem = MemorySession()
            mem.set_dc(dc_id, server_addr, port)
            mem.auth_key = auth_key
            c = TelegramClient(mem, API_ID, API_HASH)
            await c.connect()
            extra_clients.append(c)

        all_clients = [client] + extra_clients
        uploaded_bytes = 0
        lock = asyncio.Lock()
        part_queue: asyncio.Queue[tuple[int, bytes] | None] = asyncio.Queue(maxsize=workers * 2)

        async def reader():
            with open(file_path, "rb") as f:
                for idx in range(total_parts):
                    if job["cancelled"]:
                        break
                    chunk = f.read(part_size)
                    await part_queue.put((idx, chunk))
            for _ in range(len(all_clients)):
                await part_queue.put(None)

        async def worker(c: TelegramClient):
            nonlocal uploaded_bytes
            while True:
                item = await part_queue.get()
                if item is None:
                    break
                if job["cancelled"]:
                    continue
                idx, chunk = item
                for attempt in range(4):
                    try:
                        await c(SaveBigFilePartRequest(file_id, idx, total_parts, chunk))
                        break
                    except FloodWaitError as fw:
                        await asyncio.sleep(fw.seconds + 1)
                    except Exception:
                        if attempt == 3:
                            raise
                        await asyncio.sleep(1.5)
                async with lock:
                    uploaded_bytes += len(chunk)
                    await progress_cb(min(uploaded_bytes, file_size), file_size)

        await asyncio.gather(reader(), *(worker(c) for c in all_clients))
        if job["cancelled"]:
            raise asyncio.CancelledError()
        return InputFileBig(id=file_id, parts=total_parts, name=file_name)
    finally:
        for c in extra_clients:
            try:
                await c.disconnect()
            except Exception:
                pass


def looks_like_direct_video(url: str) -> bool:
    path = urlparse(url).path.lower()
    if any(path.endswith(ext) for ext in DIRECT_VIDEO_EXTS):
        return True
    low = url.lower()
    if "googleusercontent.com" in low or "mime=video/mp4" in low or any(f"{ext}?" in low or f"{ext}&" in low for ext in DIRECT_VIDEO_EXTS):
        return True
    return False


def _pick_best_html_video(candidates: list) -> str:
    bad_tokens = ("blank.mp4", "fluidplayer.com/static", "/static/", "preview", "trailer", "thumb", "poster", "sprite", "ad_", "ads/")
    cleaned = []
    seen = set()
    for raw in candidates:
        u = raw.strip().replace("\\/", "/").replace("&amp;", "&").strip("'\" ")
        if not u.startswith(("http://", "https://")):
            continue
        low = u.lower()
        if any(tok in low for tok in bad_tokens):
            continue
        if u in seen:
            continue
        seen.add(u)
        cleaned.append(u)
    if not cleaned:
        return ""
    mp4s = [u for u in cleaned if ".mp4" in u.lower()]
    if mp4s:
        return mp4s[0]
    return cleaned[0]


def extract_html_video_url(page_url: str) -> str:
    """Scrape a direct video URL (.mp4/.mkv/.webm) from a webpage HTML response."""
    import urllib.request
    try:
        req = urllib.request.Request(
            page_url,
            headers={
                "User-Agent": BROWSER_UA,
                "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                "Referer": page_url,
            },
        )
        with urllib.request.urlopen(req, timeout=12) as resp:
            ctype = (resp.headers.get("Content-Type") or "").lower()
            if "text/html" not in ctype and "application/xhtml" not in ctype and ctype != "":
                return ""
            html = resp.read(2 * 1024 * 1024).decode("utf-8", errors="ignore")
    except Exception:
        return ""

    patterns = [
        r'<meta[^>]+property=["\']og:video(?::url|:secure_url)?["\'][^>]+content=["\'](https?://[^"\']+)["\']',
        r'<source[^>]+src=["\'](https?://[^"\']+\.(?:mp4|mkv|webm|m4v)(?:\?[^"\']*)?)["\']',
        r'<video[^>]+src=["\'](https?://[^"\']+\.(?:mp4|mkv|webm|m4v)(?:\?[^"\']*)?)["\']',
        r'["\']?(?:file|video_url|contentUrl|src)["\']?\s*[:=]\s*["\'](https?:\\?/\\?/[^"\']+\.(?:mp4|mkv|webm|m4v)(?:\?[^"\']*)?)["\']',
        r'(https?://[^"\'\s<>]+\.(?:mp4|mkv|webm|m4v)(?:\?[^"\'\s<>]*)?)',
    ]
    found = []
    for pat in patterns:
        found.extend(re.findall(pat, html, flags=re.IGNORECASE))
    return _pick_best_html_video(found)


def _run_aria2_with_progress(
    url: str,
    out_path: str,
    loop,
    status_msg,
    job: dict,
    btn,
    conns: int,
    referer: str,
    low_speed_limit: str = "",
    prefix: str = "Downloading",
    timeout_sec: int = 1800,
) -> tuple:
    out_dir = os.path.dirname(out_path)
    out_name = os.path.basename(out_path)
    cmd = [
        "aria2c", "-x", str(conns), "-s", str(conns), "-k", "1M",
        f"--max-connection-per-server={conns}", "--summary-interval=3",
        "--disable-ipv6=true", "--async-dns=false",
        "--file-allocation=none", "--continue=true",
        "--max-tries=3", "--retry-wait=2",
        "--connect-timeout=15", "--timeout=30",
        "--user-agent", BROWSER_UA,
        "--referer", referer,
    ]
    if low_speed_limit:
        cmd.append(f"--lowest-speed-limit={low_speed_limit}")
    cmd.extend(["-d", out_dir, "-o", out_name, url])

    proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    job["proc"] = proc
    last_edit = 0.0
    last_progress_ts = time.monotonic()
    last_size = -1
    stalled = False

    def watchdog():
        nonlocal stalled, last_progress_ts, last_size
        while proc.poll() is None:
            time.sleep(5)
            if job["cancelled"]:
                proc.kill()
                return
            try:
                cur_size = os.path.getsize(out_path) if os.path.exists(out_path) else 0
            except Exception:
                cur_size = 0
            if cur_size > last_size:
                last_size = cur_size
                last_progress_ts = time.monotonic()
            elif (time.monotonic() - last_progress_ts) >= 45:
                stalled = True
                try:
                    proc.kill()
                except Exception:
                    pass
                return

    wd_thread = threading.Thread(target=watchdog, daemon=True)
    wd_thread.start()
    try:
        if proc.stdout:
            for line in proc.stdout:
                if job["cancelled"]:
                    proc.kill()
                    return False, False
                m_full = re.search(r"([0-9.]+[A-Za-z]+)/([0-9.]+[A-Za-z]+)\((\d+)%\)", line)
                m_pct = re.search(r"\((\d+)%\)", line)
                if m_full or m_pct:
                    now = time.monotonic()
                    if now - last_edit >= EDIT_INTERVAL_SEC:
                        last_edit = now
                        if m_full:
                            done_s, tot_s, pct = m_full.group(1), m_full.group(2), m_full.group(3)
                            dl_m = re.search(r"DL:([0-9.]+[A-Za-z]+)", line)
                            sp_s = f" • {dl_m.group(1)}/s" if dl_m else ""
                            label = f"{prefix} ({conns}x)... {pct}% ({done_s} / {tot_s}{sp_s})"
                        else:
                            label = f"{prefix} ({conns}x)... {m_pct.group(1)}%"
                        asyncio.run_coroutine_threadsafe(
                            safe_edit(status_msg, label, buttons=btn),
                            loop,
                        )
        rc = proc.wait(timeout=timeout_sec)
        ok = rc == 0 and os.path.exists(out_path) and os.path.getsize(out_path) > 10000
        return ok, stalled
    except Exception:
        try:
            proc.kill()
        except Exception:
            pass
        return False, True
    finally:
        job["proc"] = None


def download_direct_aria2(url: str, out_path: str, loop, status_msg, job: dict, btn, referer: str = "") -> bool:
    if not shutil.which("aria2c"):
        return False
    parsed = urlparse(url)
    ref = referer or f"{parsed.scheme}://{parsed.netloc}/"

    ok, _ = _run_aria2_with_progress(
        url, out_path, loop, status_msg, job, btn,
        conns=16, referer=ref, low_speed_limit="50K",
        prefix="Downloading", timeout_sec=1800,
    )
    if ok:
        return True
    if job["cancelled"]:
        return False

    asyncio.run_coroutine_threadsafe(
        safe_edit(status_msg, "Resuming download (4x)...", buttons=btn),
        loop,
    )
    ok4, _ = _run_aria2_with_progress(
        url, out_path, loop, status_msg, job, btn,
        conns=4, referer=ref, low_speed_limit="",
        prefix="Resuming", timeout_sec=1200,
    )
    return ok4


def download_direct_curl(url: str, out_path: str, job: dict, referer: str = "") -> bool:
    if not shutil.which("curl"):
        return False
    parsed = urlparse(url)
    ref = referer or f"{parsed.scheme}://{parsed.netloc}/"
    cmd = [
        "curl", "-L", "-C", "-", "--retry", "5", "--retry-delay", "3",
        "--connect-timeout", "15", "--max-time", "1800",
        "-A", BROWSER_UA, "-e", ref, "-o", out_path, url,
    ]
    rc = run_cancellable(cmd, job, timeout=1860)
    return rc == 0 and os.path.exists(out_path) and os.path.getsize(out_path) > 10000


def download_and_prepare(url: str, work_dir: str, loop, status_msg, job: dict, btn) -> dict:
    direct_path = os.path.join(work_dir, "video.mp4")
    downloaded_file = None

    if looks_like_direct_video(url):
        if download_direct_aria2(url, direct_path, loop, status_msg, job, btn):
            downloaded_file = direct_path
        elif not job["cancelled"] and download_direct_curl(url, direct_path, job):
            downloaded_file = direct_path

    if downloaded_file is None:
        if job["cancelled"]:
            raise asyncio.CancelledError()
        last_update = 0.0

        def progress_hook(d):
            nonlocal last_update
            if job["cancelled"]:
                raise yt_dlp.utils.DownloadError("Cancelled by user")
            if d["status"] == "downloading":
                now = time.monotonic()
                if now - last_update >= EDIT_INTERVAL_SEC:
                    last_update = now
                    total = d.get("total_bytes") or d.get("total_bytes_estimate") or 0
                    done = d.get("downloaded_bytes", 0)
                    done_mb = done / (1024 * 1024)
                    if total:
                        tot_mb = total / (1024 * 1024)
                        pct = f"{int(done / total * 100)}% ({done_mb:.1f} MB / {tot_mb:.1f} MB)"
                    else:
                        pct = f"{done_mb:.1f} MB"
                    asyncio.run_coroutine_threadsafe(
                        safe_edit(status_msg, f"Downloading... {pct}", buttons=btn), loop
                    )

        ydl_opts = {
            "outtmpl": os.path.join(work_dir, "video.%(ext)s"),
            "format": "bv*[vcodec^=avc1]+ba[acodec^=mp4a]/bv*+ba/b",
            "merge_output_format": "mp4",
            "noplaylist": True,
            "quiet": True,
            "continuedl": True,
            "retries": 10,
            "fragment_retries": 10,
            "concurrent_fragment_downloads": 16,
            "http_headers": {"User-Agent": BROWSER_UA, "Referer": url},
            "progress_hooks": [progress_hook],
        }
        if shutil.which("aria2c"):
            ydl_opts["external_downloader"] = "aria2c"
            ydl_opts["external_downloader_args"] = {
                "default": ["-x", "16", "-s", "16", "-k", "1M", "--min-split-size=1M", "--file-allocation=none"]
            }

        ydl_err = None
        try:
            with yt_dlp.YoutubeDL(ydl_opts) as ydl:
                info = ydl.extract_info(url, download=True)
                downloaded_file = ydl.prepare_filename(info)
                mp4_candidate = os.path.splitext(downloaded_file)[0] + ".mp4"
                if os.path.exists(mp4_candidate):
                    downloaded_file = mp4_candidate
        except Exception as e:
            ydl_err = e

        # Fallback for unsupported HTML video pages: scrape direct .mp4 and pass page URL as Referer
        if (downloaded_file is None or not os.path.exists(downloaded_file)) and not job["cancelled"]:
            asyncio.run_coroutine_threadsafe(
                safe_edit(status_msg, "Scanning webpage for direct video stream...", buttons=btn),
                loop,
            )
            scraped_url = extract_html_video_url(url)
            if scraped_url:
                if download_direct_aria2(scraped_url, direct_path, loop, status_msg, job, btn, referer=url):
                    downloaded_file = direct_path
                elif not job["cancelled"] and download_direct_curl(scraped_url, direct_path, job, referer=url):
                    downloaded_file = direct_path
            elif ydl_err is not None:
                raise ydl_err

    if job["cancelled"]:
        raise asyncio.CancelledError()
    if not downloaded_file or not os.path.exists(downloaded_file):
        raise RuntimeError("Downloaded file not found.")

    final_path, duration, width, height, thumb_path = finalize_video_metadata(downloaded_file, work_dir, job)
    return {
        "path": final_path,
        "size": os.path.getsize(final_path),
        "duration": duration,
        "width": width,
        "height": height,
        "thumb": thumb_path,
    }

client = TelegramClient(SESSION_PATH, API_ID, API_HASH).start(bot_token=BOT_TOKEN)


@client.on(events.NewMessage(pattern=r"^/(start|backup)$"))
async def start_cmd(event):
    touch_activity()
    save_last_chat_id(event.chat_id)
    if BACKUP_CHANNEL_LINK:
        await event.reply(
            f"**{BOT_NAME}** is active!\nSend any video link here, or share it from the Linktovid app.",
            buttons=[[Button.url("📂 View Backup Channel", BACKUP_CHANNEL_LINK)]],
        )
    else:
        await event.reply(f"**{BOT_NAME}** is active! Send any video link to download.")


@client.on(events.NewMessage(pattern=r"^/id$"))
async def id_cmd(event):
    touch_activity()
    save_last_chat_id(event.chat_id)
    await event.reply(f"Your Chat ID: `{event.chat_id}`")


@client.on(events.CallbackQuery)
async def callback_handler(event):
    touch_activity()
    data = event.data.decode("utf-8", errors="ignore")
    if data.startswith("cancel:"):
        job_id = int(data.split(":", 1)[1])
        job = jobs.get(job_id)
        if job:
            job["cancelled"] = True
            proc = job.get("proc")
            if proc is not None:
                try:
                    proc.kill()
                except Exception:
                    pass
            task = job.get("task")
            if task and not task.done():
                task.cancel()
        pending = pending_titles.get(event.chat_id)
        if pending and pending.get("job_id") == job_id and not pending["future"].done():
            pending["future"].set_result(None)
        await event.answer("Cancelling...")
    elif data.startswith("autotitle:"):
        job_id = int(data.split(":", 1)[1])
        pending = pending_titles.get(event.chat_id)
        if pending and pending.get("job_id") == job_id and not pending["future"].done():
            pending["future"].set_result(pending.get("auto_title", ""))
        await event.answer("Using auto-detected title...")
    elif data.startswith("notitle:"):
        job_id = int(data.split(":", 1)[1])
        pending = pending_titles.get(event.chat_id)
        if pending and pending.get("job_id") == job_id and not pending["future"].done():
            pending["future"].set_result("")
        await event.answer("Continuing without title...")


async def process_video_job(chat_id: int, url: str, status_msg, reply_to_id: int | None = None, preset_title: str | None = None):
    touch_activity()
    job_id = status_msg.id
    job = jobs[job_id]
    btn = cancel_button(job_id)
    loop = asyncio.get_running_loop()

    url_hash = hashlib.md5(url.encode("utf-8")).hexdigest()[:12]
    work_dir = os.path.join(str(Path.home() / "bot_cache"), f"bot{BOT_ID}_{url_hash}")
    os.makedirs(work_dir, exist_ok=True)

    try:
        custom_title = preset_title
        if custom_title is None:
            auto_title = await loop.run_in_executor(None, detect_auto_title, url)
            fut = loop.create_future()
            pending_titles[chat_id] = {"future": fut, "job_id": job_id, "auto_title": auto_title}
            if auto_title:
                prompt_text = (
                    f"Detected title:\n{auto_title}\n\n"
                    "Send a new title within 30s to edit, or tap a button (keeps auto title on timeout):"
                )
            else:
                prompt_text = "Send a title for this video within 30s (or tap No Title):"
            await safe_edit(
                status_msg,
                prompt_text,
                buttons=title_buttons(job_id, has_auto=bool(auto_title)),
            )
            try:
                res = await asyncio.wait_for(fut, timeout=30.0)
                if res is None or job["cancelled"]:
                    raise asyncio.CancelledError()
                custom_title = res
            except asyncio.TimeoutError:
                custom_title = auto_title
            finally:
                pending_titles.pop(chat_id, None)

        if job["cancelled"]:
            raise asyncio.CancelledError()

        if download_lock.locked():
            await safe_edit(status_msg, "Queued — waiting for current download...", buttons=btn)

        async with download_lock:
            if job["cancelled"]:
                raise asyncio.CancelledError()
            for dl_attempt in range(5):
                try:
                    await safe_edit(status_msg, "Starting download...", buttons=btn)
                    result = await asyncio.to_thread(
                        download_and_prepare, url, work_dir, loop, status_msg, job, btn
                    )
                    break
                except asyncio.CancelledError:
                    raise
                except Exception:
                    if job["cancelled"] or dl_attempt == 4:
                        raise
                    await safe_edit(status_msg, "Network changed, resuming download...", buttons=btn)
                    await asyncio.sleep(5)

        if result["size"] > MAX_VIDEO_BYTES:
            await safe_edit(status_msg, "Video is over the 3 GB limit.")
            return
        upload_parts = await asyncio.to_thread(split_or_compress_for_telegram, result["path"], work_dir, result["duration"], job)

        if upload_lock.locked():
            await safe_edit(status_msg, "Waiting for previous upload to finish...", buttons=btn)

        async with upload_lock:
            if job["cancelled"]:
                raise asyncio.CancelledError()
            last_ul_update = 0.0

            async def ul_progress_callback(current, total):
                nonlocal last_ul_update
                if job["cancelled"]:
                    raise asyncio.CancelledError()
                now = time.monotonic()
                if now - last_ul_update >= EDIT_INTERVAL_SEC or current == total:
                    last_ul_update = now
                    pct = int((current / total) * 100) if total else 0
                    mb_done = current / (1024 * 1024)
                    mb_total = total / (1024 * 1024)
                    await safe_edit(
                        status_msg,
                        f"Uploading to Telegram... {pct}% ({mb_done:.1f} / {mb_total:.1f} MB)",
                        buttons=btn,
                    )

            await safe_edit(status_msg, "Uploading to Telegram... 0%", buttons=btn)
            attributes = [
                DocumentAttributeVideo(
                    duration=result["duration"],
                    w=result["width"],
                    h=result["height"],
                    supports_streaming=True,
                )
            ]
            for idx, part_path in enumerate(upload_parts, 1):
                part_caption = custom_title[:1024] if custom_title else None
                if len(upload_parts) > 1:
                    part_caption = f"{part_caption or 'Video'} (Part {idx}/{len(upload_parts)})"[:1024]
                uploaded_file = await fast_upload_file(client, part_path, ul_progress_callback, job, workers=5)
                sent_msg = await client.send_file(
                    chat_id,
                    file=uploaded_file,
                    thumb=result["thumb"],
                    caption=part_caption,
                    reply_to=reply_to_id,
                    supports_streaming=True,
                    attributes=attributes,
                )
                if BACKUP_CHANNEL_ID and str(chat_id) != BACKUP_CHANNEL_ID:
                    try:
                        await client.forward_messages(int(BACKUP_CHANNEL_ID), sent_msg)
                    except Exception as backup_exc:
                        print(f"Backup forward failed: {backup_exc}")
            await safe_delete(status_msg)

    except asyncio.CancelledError:
        await safe_edit(status_msg, "❌ Cancelled.")
    except yt_dlp.utils.DownloadError as exc:
        if job["cancelled"]:
            await safe_edit(status_msg, "❌ Cancelled.")
        else:
            msg_err = str(exc)
            if "403" in msg_err or "Forbidden" in msg_err:
                await safe_edit(status_msg, "This link is IP-locked or expired (403). Grab it on the same Wi-Fi/hotspot as your host and try again.")
            else:
                await safe_edit(status_msg, f"Could not download that link: {msg_err[:300]}")
    except Exception as exc:
        if job["cancelled"]:
            await safe_edit(status_msg, "❌ Cancelled.")
        else:
            await safe_edit(status_msg, f"Error: {str(exc)[:300]}")
    finally:
        jobs.pop(job_id, None)
        touch_activity()
        shutil.rmtree(work_dir, ignore_errors=True)


@client.on(events.NewMessage)
async def link_handler(event):
    touch_activity()
    if not event.is_channel:
        save_last_chat_id(event.chat_id)
    if event.is_channel and not event.is_group:
        return
    if event.fwd_from and getattr(event.fwd_from, "from_id", None) and hasattr(event.fwd_from.from_id, "channel_id"):
        cid = int(f"-100{event.fwd_from.from_id.channel_id}")
        await event.reply(f"Channel ID: `{cid}`")
        return

    text = event.raw_text or ""
    if text.startswith("/"):
        return

    match = URL_REGEX.search(text)
    if not match:
        pending = pending_titles.get(event.chat_id)
        if pending and not pending["future"].done() and text.strip():
            pending["future"].set_result(text.strip())
        return

    url = re.sub(r"^https?", lambda m: m.group(0).lower(), match.group(0))
    if is_duplicate_request(event.chat_id, url):
        return
    status_msg = await event.reply("Starting...")
    job = {"task": None, "proc": None, "cancelled": False}
    jobs[status_msg.id] = job
    job["task"] = asyncio.create_task(process_video_job(event.chat_id, url, status_msg, reply_to_id=event.id))


async def queue_watcher():
    """Poll ~/.linktovid/queue_bot_<id>.jsonl for links shared from the Android app or Sleep/Wake watcher."""
    while True:
        try:
            if QUEUE_FILE.exists():
                lines = QUEUE_FILE.read_text(encoding="utf-8").splitlines()
                if lines:
                    QUEUE_FILE.write_text("", encoding="utf-8")
                    for line in lines:
                        line = line.strip()
                        if not line:
                            continue
                        item = json.loads(line)
                        url = item.get("url", "").strip()
                        title = item.get("title", "").strip()
                        dest = str(item.get("chat_id") or get_default_chat_id())
                        if url and dest and not is_duplicate_request(int(dest), url):
                            dest_id = int(dest)
                            status_msg = await client.send_message(dest_id, f"Processing link:\n{url}")
                            job = {"task": None, "proc": None, "cancelled": False}
                            jobs[status_msg.id] = job
                            preset = None if title == "" and "chat_id" in item else title
                            job["task"] = asyncio.create_task(
                                process_video_job(dest_id, url, status_msg, preset_title=preset)
                            )
        except Exception as exc:
            print(f"Queue watcher error: {exc}")
        await asyncio.sleep(2.0)


def cleanup_unwanted_cache(bot_id: int | str) -> None:
    """Clear leftover download temp files, stale cache, and oversized logs before sleeping."""
    try:
        cache_root = Path.home() / "bot_cache"
        prefix = f"bot{bot_id}_"
        now = time.time()
        other_active = False
        try:
            for pf in LINKTOVID_DIR.glob("bot_*.pid"):
                if pf.name == f"bot_{bot_id}.pid":
                    continue
                if is_pid_alive(pf):
                    other_active = True
                    break
        except Exception:
            pass
        if cache_root.exists():
            for entry in list(cache_root.iterdir()):
                try:
                    if entry.name.startswith(prefix):
                        if entry.is_dir():
                            shutil.rmtree(entry, ignore_errors=True)
                        else:
                            entry.unlink(missing_ok=True)
                    elif not other_active:
                        if entry.is_dir():
                            shutil.rmtree(entry, ignore_errors=True)
                        else:
                            entry.unlink(missing_ok=True)
                    elif (now - entry.stat().st_mtime) > 1800:
                        if entry.is_dir():
                            shutil.rmtree(entry, ignore_errors=True)
                        else:
                            entry.unlink(missing_ok=True)
                except Exception:
                    pass
        yt_cache = Path.home() / ".cache" / "yt-dlp"
        if yt_cache.exists() and not other_active:
            shutil.rmtree(yt_cache, ignore_errors=True)
        watch_log = LINKTOVID_DIR / f"watch_{bot_id}.log"
        if watch_log.exists() and watch_log.stat().st_size > 1_048_576:
            try:
                watch_log.write_text("", encoding="utf-8")
            except Exception:
                pass
    except Exception as exc:
        print(f"Cache cleanup warning: {exc}")


async def inactivity_watcher():
    """Automatically shut down heavy bot engine after 3 minutes of inactivity."""
    while True:
        await asyncio.sleep(10)
        if not jobs and not pending_titles and (time.monotonic() - last_activity) >= IDLE_TIMEOUT_SEC:
            print(f"[{BOT_NAME}] Idle for 3 minutes. Clearing cache & entering sleep...")
            cleanup_unwanted_cache(BOT_ID)
            try:
                PID_FILE.unlink(missing_ok=True)
            except Exception:
                pass
            sleep_pid = LINKTOVID_DIR / f"sleep_{BOT_ID}.pid"
            if POWER_MODE in ("ALWAYS_ON", "SCHEDULED") and not is_pid_alive(sleep_pid):
                try:
                    subprocess.Popen(
                        [sys.executable, str(Path(__file__).resolve()), "--bot-id", str(BOT_ID), "--watch"],
                        stdout=open(LINKTOVID_DIR / f"watch_{BOT_ID}.log", "a", encoding="utf-8"),
                        stderr=subprocess.STDOUT,
                    )
                except Exception:
                    pass
            await client.disconnect()
            break


async def main():
    print(f"[{BOT_NAME}] (slot {BOT_ID}) is awake on Termux (auto-off after 3m idle)!")
    touch_activity()
    asyncio.create_task(queue_watcher())
    asyncio.create_task(inactivity_watcher())
    try:
        await client.run_until_disconnected()
    finally:
        cleanup_unwanted_cache(BOT_ID)
        try:
            PID_FILE.unlink(missing_ok=True)
        except Exception:
            pass


if __name__ == "__main__":
    client.loop.run_until_complete(main())
