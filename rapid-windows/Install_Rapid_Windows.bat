@echo off
echo Installing Python dependencies...
python -m pip install -U pip
python -m pip install -r requirements.txt
echo Installing FFmpeg and Aria2 via winget...
winget install -e --id Gyan.FFmpeg --accept-source-agreements --accept-package-agreements
winget install -e --id aria2.aria2 --accept-source-agreements --accept-package-agreements
echo Setup complete!
pause
