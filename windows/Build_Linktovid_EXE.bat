@echo off
python -m pip install pyinstaller
pyinstaller --noconfirm --onefile --windowed --icon=icon.ico --name="Linktovid-Windows" --add-data "icon.ico;." --add-data "logo.png;." --add-data "linktovid_bot.py;." "linktovid_windows_gui.py"
echo Built dist\Linktovid-Windows.exe
pause
