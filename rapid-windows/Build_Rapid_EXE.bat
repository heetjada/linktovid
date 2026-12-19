@echo off
python -m pip install pyinstaller
pyinstaller --noconfirm --onefile --windowed --icon=icon.ico --name="Linktovid-Rapid-Windows" --add-data "icon.ico;." --add-data "logo.png;." --add-data "linktovid_bot.py;." "linktovid_rapid_windows_gui.py"
echo Built dist\Linktovid-Rapid-Windows.exe
pause
