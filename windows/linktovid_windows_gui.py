import ctypes
import json
import os
import re
import subprocess
import sys
import threading
import time
import tkinter as tk
import urllib.request
import webbrowser
from pathlib import Path
from tkinter import filedialog, messagebox, scrolledtext, ttk

IS_RAPID = False
APP_TITLE = "Linktovid Rapid (Windows)" if IS_RAPID else "Linktovid (Windows)"
ACCENT_PRIMARY = "#00E5FF" if IS_RAPID else "#6366F1"
ACCENT_SECONDARY = "#FFB300" if IS_RAPID else "#10B981"
BG_BLACK = "#000000"
BG_CARD = "#0D0E12"
BG_INPUT = "#161821"
FG_TEXT = "#F8FAFC"
FG_MUTED = "#94A3B8"

MAX_BOTS = 5
DEFAULT_CODE_URL = "https://raw.githubusercontent.com/heetjada/linktovid/main/linktovid_bot.py"
LINKTOVID_DIR = Path.home() / ".linktovid"
BOTS_CONFIG_PATH = LINKTOVID_DIR / "bots.json"
APP_SETTINGS_PATH = LINKTOVID_DIR / "windows_app.json"

DEFAULT_BOT = {
    "id": "1",
    "name": "Linktovid (@heetjada_bot)",
    "apiId": 33243174,
    "apiHash": "140968e2acab6488b3b4f9f42d74e2bc",
    "botToken": "9298522690:AAFLX3vgdJuRXqBcQJW5m_aTVs1Zu98KplU",
    "targetChatId": "5407085051",
    "backupChannelId": "-1005856573940",
    "backupChannelLink": "https://t.me/+0shfj5Rk8vVjYWVl",
    "powerMode": "AUTO_OFF_3M",
    "scheduleStart": "08:00 AM",
    "scheduleEnd": "11:00 PM",
    "scheduleDays": [time.strftime("%a").upper()[:3]],
    "largeFileMode": "SPLIT",
}


def resource_path(name: str) -> Path:
    base = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent))
    return base / name


def set_keep_awake(enable: bool):
    if sys.platform != "win32":
        return
    try:
        ES_CONTINUOUS = 0x80000000
        ES_SYSTEM_REQUIRED = 0x00000001
        flags = (ES_CONTINUOUS | ES_SYSTEM_REQUIRED) if enable else ES_CONTINUOUS
        ctypes.windll.kernel32.SetThreadExecutionState(flags)
    except Exception:
        pass


def get_startup_enabled() -> bool:
    if sys.platform != "win32":
        return False
    try:
        import winreg
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Software\Microsoft\Windows\CurrentVersion\Run", 0, winreg.KEY_READ) as key:
            winreg.QueryValueEx(key, "LinktovidApp")
            return True
    except Exception:
        return False


def set_startup_enabled(enable: bool):
    if sys.platform != "win32":
        return
    import winreg
    key_path = r"Software\Microsoft\Windows\CurrentVersion\Run"
    with winreg.OpenKey(winreg.HKEY_CURRENT_USER, key_path, 0, winreg.KEY_SET_VALUE) as key:
        if enable:
            exe = sys.executable if getattr(sys, "frozen", False) else f'"{sys.executable}" "{Path(__file__).resolve()}"'
            winreg.SetValueEx(key, "LinktovidApp", 0, winreg.REG_SZ, exe)
        else:
            try:
                winreg.DeleteValue(key, "LinktovidApp")
            except FileNotFoundError:
                pass


class LinktovidDesktopApp:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title(APP_TITLE)
        self.root.geometry("880x680")
        self.root.configure(bg=BG_BLACK)
        try:
            ico = resource_path("icon.ico")
            if ico.exists():
                self.root.iconbitmap(str(ico))
        except Exception:
            pass

        LINKTOVID_DIR.mkdir(parents=True, exist_ok=True)
        self.config = self.load_config()
        self.app_settings = self.load_app_settings()
        self.proc: subprocess.Popen | None = None
        self.tray_icon = None

        self.setup_styles()
        self.build_ui()
        self.refresh_bot_list()
        self.root.protocol("WM_DELETE_WINDOW", self.on_close)

    def load_config(self) -> dict:
        if BOTS_CONFIG_PATH.exists():
            try:
                data = json.loads(BOTS_CONFIG_PATH.read_text(encoding="utf-8"))
                if data.get("bots"):
                    return data
            except Exception:
                pass
        data = {"defaultBotId": "1", "bots": [dict(DEFAULT_BOT)]}
        BOTS_CONFIG_PATH.write_text(json.dumps(data, indent=2), encoding="utf-8")
        return data

    def save_config(self):
        BOTS_CONFIG_PATH.write_text(json.dumps(self.config, indent=2), encoding="utf-8")

    def load_app_settings(self) -> dict:
        if APP_SETTINGS_PATH.exists():
            try:
                return json.loads(APP_SETTINGS_PATH.read_text(encoding="utf-8"))
            except Exception:
                pass
        return {"codeUrl": DEFAULT_CODE_URL, "keepAwake": IS_RAPID, "minimizeToTray": True}

    def save_app_settings(self):
        APP_SETTINGS_PATH.write_text(json.dumps(self.app_settings, indent=2), encoding="utf-8")

    def setup_styles(self):
        style = ttk.Style()
        style.theme_use("clam")
        style.configure("TNotebook", background=BG_BLACK, borderwidth=0)
        style.configure("TNotebook.Tab", background=BG_CARD, foreground=FG_MUTED, padding=[14, 8])
        style.map("TNotebook.Tab", background=[("selected", BG_INPUT)], foreground=[("selected", ACCENT_PRIMARY)])
        style.configure("TFrame", background=BG_BLACK)
        style.configure("Card.TFrame", background=BG_CARD)

    def build_ui(self):
        header = tk.Frame(self.root, bg=BG_BLACK, pady=10, padx=16)
        header.pack(fill="x")
        tk.Label(header, text=APP_TITLE, bg=BG_BLACK, fg=ACCENT_PRIMARY, font=("Segoe UI", 16, "bold")).pack(side="left")
        self.status_dot = tk.Label(header, text="● Stopped", bg=BG_BLACK, fg="#EF4444", font=("Segoe UI", 11, "bold"))
        self.status_dot.pack(side="right")

        self.nb = ttk.Notebook(self.root)
        self.nb.pack(fill="both", expand=True, padx=12, pady=(0, 12))

        self.tab_send = tk.Frame(self.nb, bg=BG_BLACK)
        self.tab_bots = tk.Frame(self.nb, bg=BG_BLACK)
        self.tab_settings = tk.Frame(self.nb, bg=BG_BLACK)
        self.tab_guide = tk.Frame(self.nb, bg=BG_BLACK)

        self.nb.add(self.tab_send, text="  Send & Run  ")
        self.nb.add(self.tab_bots, text="  Bots & Power  ")
        self.nb.add(self.tab_settings, text="  Tray & Code  ")
        self.nb.add(self.tab_guide, text="  Beginner Guide  ")

        self.build_send_tab()
        self.build_bots_tab()
        self.build_settings_tab()
        self.build_guide_tab()

    def build_send_tab(self):
        f = tk.Frame(self.tab_send, bg=BG_BLACK, padx=14, pady=12)
        f.pack(fill="both", expand=True)

        row1 = tk.Frame(f, bg=BG_BLACK)
        row1.pack(fill="x", pady=(0, 10))
        tk.Label(row1, text="Active Bot:", bg=BG_BLACK, fg=FG_TEXT, font=("Segoe UI", 10, "bold")).pack(side="left")
        self.selected_bot_var = tk.StringVar()
        self.bot_combo = ttk.Combobox(row1, textvariable=self.selected_bot_var, state="readonly", width=36)
        self.bot_combo.pack(side="left", padx=10)

        tk.Button(row1, text="Start Bot", bg=ACCENT_PRIMARY, fg="#000000", font=("Segoe UI", 9, "bold"),
                  command=lambda: self.start_bot(watch=False), relief="flat", padx=12, pady=5).pack(side="left", padx=4)
        tk.Button(row1, text="Sleep/Wake", bg=ACCENT_SECONDARY, fg="#000000", font=("Segoe UI", 9, "bold"),
                  command=lambda: self.start_bot(watch=True), relief="flat", padx=12, pady=5).pack(side="left", padx=4)
        tk.Button(row1, text="Stop", bg="#EF4444", fg="#FFFFFF", font=("Segoe UI", 9, "bold"),
                  command=self.stop_bot, relief="flat", padx=12, pady=5).pack(side="left", padx=4)
        tk.Button(row1, text="Open Bot in Telegram", bg=BG_INPUT, fg=ACCENT_PRIMARY, font=("Segoe UI", 9, "bold"),
                  command=self.open_bot_telegram, relief="flat", padx=10, pady=5).pack(side="left", padx=4)

        tk.Label(f, text="Video Link (YouTube, Instagram, Direct MP4/M3U8):", bg=BG_BLACK, fg=FG_MUTED).pack(anchor="w")
        self.link_entry = tk.Entry(f, bg=BG_INPUT, fg=FG_TEXT, insertbackground=FG_TEXT, font=("Segoe UI", 11), relief="flat")
        self.link_entry.pack(fill="x", ipady=8, pady=(4, 8))

        tk.Label(f, text="Custom Title (Optional):", bg=BG_BLACK, fg=FG_MUTED).pack(anchor="w")
        self.title_entry = tk.Entry(f, bg=BG_INPUT, fg=FG_TEXT, insertbackground=FG_TEXT, font=("Segoe UI", 10), relief="flat")
        self.title_entry.pack(fill="x", ipady=6, pady=(4, 10))

        tk.Button(f, text="Send Link to Telegram Bot", bg=ACCENT_PRIMARY, fg="#000000",
                  font=("Segoe UI", 11, "bold"), command=self.send_link, relief="flat", pady=10).pack(fill="x", pady=(0, 10))

        tk.Label(f, text="Live Bot Log:", bg=BG_BLACK, fg=FG_MUTED).pack(anchor="w")
        self.log_box = scrolledtext.ScrolledText(f, bg=BG_CARD, fg="#E2E8F0", font=("Consolas", 9), relief="flat", height=14)
        self.log_box.pack(fill="both", expand=True, pady=(4, 0))

    def build_bots_tab(self):
        f = tk.Frame(self.tab_bots, bg=BG_BLACK, padx=14, pady=12)
        f.pack(fill="both", expand=True)

        top = tk.Frame(f, bg=BG_BLACK)
        top.pack(fill="x", pady=(0, 8))
        tk.Label(top, text="Saved Bots (Max 5)", bg=BG_BLACK, fg=FG_TEXT, font=("Segoe UI", 12, "bold")).pack(side="left")
        tk.Button(top, text="Import JSON", bg=BG_INPUT, fg=FG_TEXT, command=self.import_bots_json, relief="flat", padx=10, pady=4).pack(side="right", padx=4)
        tk.Button(top, text="Export JSON", bg=BG_INPUT, fg=FG_TEXT, command=self.export_bots_json, relief="flat", padx=10, pady=4).pack(side="right", padx=4)
        tk.Button(top, text="+ Add Bot", bg=ACCENT_PRIMARY, fg="#000000", font=("Segoe UI", 9, "bold"),
                  command=self.add_new_bot, relief="flat", padx=10, pady=4).pack(side="right", padx=4)

        self.bots_listbox = tk.Listbox(f, bg=BG_CARD, fg=FG_TEXT, selectbackground=ACCENT_PRIMARY, selectforeground="#000000",
                                       font=("Segoe UI", 10), height=7, relief="flat")
        self.bots_listbox.pack(fill="x", pady=(0, 8))

        btns = tk.Frame(f, bg=BG_BLACK)
        btns.pack(fill="x", pady=(0, 10))
        tk.Button(btns, text="Edit Selected", bg=BG_INPUT, fg=FG_TEXT, command=self.edit_selected_bot, relief="flat", padx=12, pady=5).pack(side="left", padx=4)
        tk.Button(btns, text="Set as Default ★", bg=ACCENT_SECONDARY, fg="#000000", font=("Segoe UI", 9, "bold"),
                  command=self.set_default_bot, relief="flat", padx=12, pady=5).pack(side="left", padx=4)
        tk.Button(btns, text="Delete Selected", bg="#EF4444", fg="#FFFFFF", command=self.delete_selected_bot, relief="flat", padx=12, pady=5).pack(side="left", padx=4)

        info = ("Power Modes:\n"
                "• AUTO_OFF_3M: Sleeps after 3 minutes idle.\n"
                "• SCHEDULED: Lightweight Sleep/Wake polling inside your Start/End hours.\n"
                "• ALWAYS_ON: Lightweight 24/7 Sleep/Wake polling.\n\n"
                "Videos 1.95 GB - 3.0 GB: Choose Instant Lossless 2-Part Split (default) or Compress to 1.9 GB.")
        tk.Label(f, text=info, bg=BG_CARD, fg=FG_MUTED, justify="left", padx=12, pady=12).pack(fill="x")

    def build_settings_tab(self):
        f = tk.Frame(self.tab_settings, bg=BG_BLACK, padx=14, pady=12)
        f.pack(fill="both", expand=True)

        self.startup_var = tk.BooleanVar(value=get_startup_enabled())
        tk.Checkbutton(f, text="Start Linktovid automatically with Windows", variable=self.startup_var,
                       command=self.toggle_startup, bg=BG_BLACK, fg=FG_TEXT, selectcolor=BG_INPUT,
                       activebackground=BG_BLACK, activeforeground=FG_TEXT).pack(anchor="w", pady=4)

        self.tray_var = tk.BooleanVar(value=self.app_settings.get("minimizeToTray", True))
        tk.Checkbutton(f, text="Minimize to System Tray on close (when pystray is installed)", variable=self.tray_var,
                       command=self.save_toggles, bg=BG_BLACK, fg=FG_TEXT, selectcolor=BG_INPUT,
                       activebackground=BG_BLACK, activeforeground=FG_TEXT).pack(anchor="w", pady=4)

        self.awake_var = tk.BooleanVar(value=self.app_settings.get("keepAwake", IS_RAPID))
        tk.Checkbutton(f, text="Keep PC awake while bot is running", variable=self.awake_var,
                       command=self.save_toggles, bg=BG_BLACK, fg=FG_TEXT, selectcolor=BG_INPUT,
                       activebackground=BG_BLACK, activeforeground=FG_TEXT).pack(anchor="w", pady=4)

        tk.Label(f, text="Bot Script GitHub URL (Pre-filled):", bg=BG_BLACK, fg=FG_MUTED).pack(anchor="w", pady=(14, 4))
        self.url_var = tk.StringVar(value=self.app_settings.get("codeUrl", DEFAULT_CODE_URL))
        self.url_entry = tk.Entry(f, textvariable=self.url_var, bg=BG_INPUT, fg=FG_TEXT, state="disabled", relief="flat")
        self.url_entry.pack(fill="x", ipady=6)

        url_btns = tk.Frame(f, bg=BG_BLACK)
        url_btns.pack(fill="x", pady=8)
        self.url_unlocked = False
        self.unlock_btn = tk.Button(url_btns, text="Edit URL", bg=BG_INPUT, fg=FG_TEXT, command=self.toggle_url_lock, relief="flat", padx=10, pady=5)
        self.unlock_btn.pack(side="left", padx=(0, 8))
        tk.Button(url_btns, text="Update linktovid_bot.py from GitHub", bg=ACCENT_PRIMARY, fg="#000000",
                  font=("Segoe UI", 9, "bold"), command=self.update_bot_script, relief="flat", padx=12, pady=5).pack(side="left")

    def build_guide_tab(self):
        f = tk.Frame(self.tab_guide, bg=BG_BLACK, padx=14, pady=12)
        f.pack(fill="both", expand=True)
        guide_text = (
            f"{APP_TITLE} — Quick Guide\n\n"
            "1. First-Time Install: Double-click Install_Windows.bat (or Install_Rapid_Windows.bat) once.\n"
            "   It installs Python packages (telethon, yt-dlp, cryptg) plus FFmpeg and Aria2.\n\n"
            "2. Open your bot in Telegram and tap Start (or send /id).\n"
            "   Your Chat ID is remembered automatically.\n\n"
            "3. Click 'Start Bot' (or 'Sleep/Wake' for Scheduled / Always On mode).\n"
            "   You can now send video links directly in Telegram OR paste them in the Send & Run tab!\n\n"
            "4. Backup & Share: Use Bots & Power -> Export JSON / Import JSON to move all 5 bots\n"
            "   between Android and Windows in one click."
        )
        tk.Label(f, text=guide_text, bg=BG_CARD, fg=FG_TEXT, justify="left", font=("Segoe UI", 10), padx=16, pady=16).pack(fill="x")

    def open_bot_telegram(self):
        bot = self.get_active_bot()
        m = re.search(r"@([A-Za-z0-9_]{3,})", bot.get("name", ""))
        uname = m.group(1) if m else ("heetjada_bot" if str(bot.get("botToken", "")) == str(DEFAULT_BOT["botToken"]) else "")
        webbrowser.open(f"https://t.me/{uname}?start=linktovid" if uname else "https://t.me/")

    def get_active_bot(self) -> dict:
        sel = self.selected_bot_var.get()
        for b in self.config["bots"]:
            if sel.startswith(f"[{b['id']}]"):
                return b
        def_id = str(self.config.get("defaultBotId", "1"))
        for b in self.config["bots"]:
            if str(b["id"]) == def_id:
                return b
        return self.config["bots"][0]

    def refresh_bot_list(self):
        bots = self.config.get("bots", [])
        def_id = str(self.config.get("defaultBotId", "1"))
        labels = [f"[{b['id']}] {b['name']}" + (" ★" if str(b["id"]) == def_id else "") for b in bots]
        self.bot_combo["values"] = labels
        if labels:
            default_label = next((x for x in labels if "★" in x), labels[0])
            self.selected_bot_var.set(default_label)
        self.bots_listbox.delete(0, "end")
        for b in bots:
            star = " ★ Default" if str(b["id"]) == def_id else ""
            self.bots_listbox.insert("end", f"[{b['id']}] {b['name']}{star}  |  {b.get('powerMode', 'AUTO_OFF_3M')}  |  3GB: {b.get('largeFileMode', 'SPLIT')}")

    def append_log(self, msg: str):
        self.root.after(0, lambda: (self.log_box.insert("end", msg + "\n"), self.log_box.see("end")))

    def start_bot(self, watch: bool = False):
        bot = self.get_active_bot()
        self.save_config()
        script_path = Path(__file__).resolve().parent / "linktovid_bot.py"
        if not script_path.exists():
            messagebox.showerror("Missing File", f"Cannot find {script_path}")
            return
        self.stop_bot()
        cmd = [sys.executable, str(script_path), "--bot-id", str(bot["id"])]
        if watch or bot.get("powerMode") in ("ALWAYS_ON", "SCHEDULED"):
            cmd.append("--watch")
        self.proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
        if self.awake_var.get():
            set_keep_awake(True)
        self.status_dot.config(text="● Watch Mode" if watch else "● Running", fg="#F59E0B" if watch else "#22C55E")
        threading.Thread(target=self._read_proc, daemon=True).start()

    def _read_proc(self):
        if not self.proc or not self.proc.stdout:
            return
        for line in self.proc.stdout:
            self.append_log(line.rstrip())
        self.root.after(0, lambda: self.status_dot.config(text="● Stopped", fg="#EF4444"))
        set_keep_awake(False)

    def stop_bot(self):
        if self.proc and self.proc.poll() is None:
            self.proc.terminate()
            self.proc = None
        set_keep_awake(False)
        self.status_dot.config(text="● Stopped", fg="#EF4444")

    def send_link(self):
        url = self.link_entry.get().strip()
        if not url:
            messagebox.showwarning("Empty Link", "Paste a video link first.")
            return
        bot = self.get_active_bot()
        qfile = LINKTOVID_DIR / f"queue_bot_{bot['id']}.jsonl"
        payload = {"url": url, "title": self.title_entry.get().strip()}
        if bot.get("targetChatId"):
            payload["chat_id"] = str(bot["targetChatId"])
        with qfile.open("a", encoding="utf-8") as fh:
            fh.write(json.dumps(payload) + "\n")
        if not self.proc or self.proc.poll() is not None:
            self.start_bot(watch=False)
        self.link_entry.delete(0, "end")
        self.title_entry.delete(0, "end")
        self.append_log(f"Queued link for {bot['name']}: {url}")

    def add_new_bot(self):
        if len(self.config["bots"]) >= MAX_BOTS:
            messagebox.showinfo("Limit Reached", f"Maximum {MAX_BOTS} bots allowed.")
            return
        used = {int(b["id"]) for b in self.config["bots"] if str(b["id"]).isdigit()}
        next_id = str(max(used, default=0) + 1)
        new_bot = {
            "id": next_id,
            "name": f"Bot {next_id}",
            "apiId": "",
            "apiHash": "",
            "botToken": "",
            "targetChatId": "",
            "backupChannelId": "",
            "backupChannelLink": "",
            "powerMode": "AUTO_OFF_3M",
            "scheduleStart": "08:00 AM",
            "scheduleEnd": "11:00 PM",
    "scheduleDays": [time.strftime("%a").upper()[:3]],
            "largeFileMode": "SPLIT",
        }
        self.open_bot_editor(new_bot, is_new=True)

    def edit_selected_bot(self):
        sel = self.bots_listbox.curselection()
        if not sel:
            return
        self.open_bot_editor(dict(self.config["bots"][sel[0]]), is_new=False)

    def open_bot_editor(self, bot: dict, is_new: bool):
        win = tk.Toplevel(self.root)
        win.title("Configure Bot")
        win.configure(bg=BG_BLACK)
        win.geometry("460x560")

        fields = {}
        for key, label in [
            ("name", "Bot Label"),
            ("apiId", "API ID"),
            ("apiHash", "API Hash"),
            ("botToken", "Bot Token"),
            ("targetChatId", "Chat ID (Optional - Auto on /start)"),
            ("scheduleStart", "Schedule Start (e.g. 08:00 AM)"),
            ("scheduleEnd", "Schedule End (e.g. 11:00 PM)"),
            ("backupChannelId", "Optional Backup Channel ID"),
            ("backupChannelLink", "Optional Backup Invite Link"),
        ]:
            tk.Label(win, text=label, bg=BG_BLACK, fg=FG_MUTED).pack(anchor="w", padx=14, pady=(6, 0))
            ent = tk.Entry(win, bg=BG_INPUT, fg=FG_TEXT, relief="flat")
            ent.insert(0, str(bot.get(key, "")))
            ent.pack(fill="x", padx=14, ipady=4)
            fields[key] = ent

        pm_var = tk.StringVar(value=bot.get("powerMode", "AUTO_OFF_3M"))
        lf_var = tk.StringVar(value=bot.get("largeFileMode", "SPLIT"))
        tk.Label(win, text="Power Mode:", bg=BG_BLACK, fg=FG_MUTED).pack(anchor="w", padx=14, pady=(8, 0))
        ttk.Combobox(win, textvariable=pm_var, values=["AUTO_OFF_3M", "SCHEDULED", "ALWAYS_ON"], state="readonly").pack(fill="x", padx=14)
        tk.Label(win, text="Schedule Days (defaults to today):", bg=BG_BLACK, fg=FG_MUTED).pack(anchor="w", padx=14, pady=(8, 0))
        days_frame = tk.Frame(win, bg=BG_BLACK)
        days_frame.pack(fill="x", padx=14)
        today_code = time.strftime("%a").upper()[:3]
        cur_days = set(bot.get("scheduleDays") or [today_code])
        day_vars = {}
        for dcode, dlabel in [("MON","Mon"),("TUE","Tue"),("WED","Wed"),("THU","Thu"),("FRI","Fri"),("SAT","Sat"),("SUN","Sun")]:
            v = tk.BooleanVar(value=(dcode in cur_days))
            day_vars[dcode] = v
            tk.Checkbutton(days_frame, text=dlabel, variable=v, bg=BG_BLACK, fg=FG_TEXT, selectcolor=BG_INPUT).pack(side="left")

        tk.Label(win, text="Videos 1.95 GB - 3.0 GB:", bg=BG_BLACK, fg=FG_MUTED).pack(anchor="w", padx=14, pady=(8, 0))
        ttk.Combobox(win, textvariable=lf_var, values=["SPLIT", "COMPRESS"], state="readonly").pack(fill="x", padx=14)

        def save():
            for k, ent in fields.items():
                val = ent.get().strip()
                if k == "apiId":
                    bot[k] = int(val) if val.isdigit() else val
                else:
                    bot[k] = val
            bot["powerMode"] = pm_var.get()
            bot["largeFileMode"] = lf_var.get()
            bot["scheduleDays"] = [dc for dc, dv in day_vars.items() if dv.get()] or [today_code]
            if is_new:
                self.config["bots"].append(bot)
            else:
                for i, b in enumerate(self.config["bots"]):
                    if str(b["id"]) == str(bot["id"]):
                        self.config["bots"][i] = bot
            self.save_config()
            self.refresh_bot_list()
            win.destroy()

        tk.Button(win, text="Save Bot", bg=ACCENT_PRIMARY, fg="#000000", font=("Segoe UI", 10, "bold"),
                  command=save, relief="flat", pady=8).pack(fill="x", padx=14, pady=14)

    def set_default_bot(self):
        sel = self.bots_listbox.curselection()
        if not sel:
            return
        self.config["defaultBotId"] = str(self.config["bots"][sel[0]]["id"])
        self.save_config()
        self.refresh_bot_list()

    def delete_selected_bot(self):
        sel = self.bots_listbox.curselection()
        if not sel or len(self.config["bots"]) <= 1:
            return
        del self.config["bots"][sel[0]]
        if not any(str(b["id"]) == str(self.config.get("defaultBotId")) for b in self.config["bots"]):
            self.config["defaultBotId"] = str(self.config["bots"][0]["id"])
        self.save_config()
        self.refresh_bot_list()

    def export_bots_json(self):
        path = filedialog.asksaveasfilename(defaultextension=".json", filetypes=[("JSON", "*.json")], initialfile="linktovid_bots.json")
        if path:
            Path(path).write_text(json.dumps(self.config, indent=2), encoding="utf-8")
            messagebox.showinfo("Exported", f"Saved all bots to {path}")

    def import_bots_json(self):
        path = filedialog.askopenfilename(filetypes=[("JSON", "*.json")])
        if not path:
            return
        try:
            data = json.loads(Path(path).read_text(encoding="utf-8"))
            bots = data.get("bots", [data] if "botToken" in data else [])
            if not bots:
                raise ValueError("No bots found in JSON.")
            self.config["bots"] = bots[:MAX_BOTS]
            self.config["defaultBotId"] = str(data.get("defaultBotId") or self.config["bots"][0]["id"])
            self.save_config()
            self.refresh_bot_list()
            messagebox.showinfo("Imported", f"Imported {len(self.config['bots'])} bot(s).")
        except Exception as exc:
            messagebox.showerror("Import Error", str(exc))

    def toggle_startup(self):
        try:
            set_startup_enabled(self.startup_var.get())
        except Exception as exc:
            messagebox.showerror("Registry Error", str(exc))

    def save_toggles(self):
        self.app_settings["minimizeToTray"] = self.tray_var.get()
        self.app_settings["keepAwake"] = self.awake_var.get()
        self.save_app_settings()

    def toggle_url_lock(self):
        self.url_unlocked = not self.url_unlocked
        self.url_entry.config(state="normal" if self.url_unlocked else "disabled")
        self.unlock_btn.config(text="Lock & Save URL" if self.url_unlocked else "Edit URL")
        if not self.url_unlocked:
            self.app_settings["codeUrl"] = self.url_var.get().strip() or DEFAULT_CODE_URL
            self.save_app_settings()

    def update_bot_script(self):
        url = self.url_var.get().strip() or DEFAULT_CODE_URL
        dest = Path(__file__).resolve().parent / "linktovid_bot.py"
        try:
            urllib.request.urlretrieve(url, dest)
            self.append_log(f"Updated linktovid_bot.py from {url}")
            messagebox.showinfo("Updated", "Bot code updated! Restart the bot to apply.")
        except Exception as exc:
            messagebox.showerror("Update Failed", str(exc))

    def on_close(self):
        if self.tray_var.get():
            try:
                import pystray
                from PIL import Image
                ico = resource_path("logo.png")
                img = Image.open(ico) if ico.exists() else Image.new("RGB", (64, 64), (0, 229, 255))
                self.root.withdraw()
                menu = pystray.Menu(
                    pystray.MenuItem("Open Linktovid", lambda: self.root.after(0, self.restore_from_tray)),
                    pystray.MenuItem("Quit", lambda: self.root.after(0, self.quit_completely)),
                )
                self.tray_icon = pystray.Icon("Linktovid", img, APP_TITLE, menu)
                threading.Thread(target=self.tray_icon.run, daemon=True).start()
                return
            except Exception:
                pass
        self.quit_completely()

    def restore_from_tray(self):
        if self.tray_icon:
            self.tray_icon.stop()
            self.tray_icon = None
        self.root.deiconify()

    def quit_completely(self):
        self.stop_bot()
        if self.tray_icon:
            self.tray_icon.stop()
        self.root.destroy()


if __name__ == "__main__":
    root = tk.Tk()
    LinktovidDesktopApp(root)
    root.mainloop()
