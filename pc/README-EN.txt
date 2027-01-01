LEARN LANGUAGE BROWSER: AI ON YOUR COMPUTER
What to run, and in what order


IN SHORT

  Once:                install.bat, then start-ai.bat
  Every day:           only start-ai.bat
  To use it away from home (once):        away.bat, then start-ai.bat
  If the phone cannot find the computer:  allow-phone.bat

You do not need to open the other files in the folder, but do not delete them.

The black windows speak Russian. The words to wait for are given below.


WHAT YOU NEED

  - A computer with Windows. Best with an NVIDIA graphics card that has
    12 GB of memory: on a weaker one the answers will be slow.
  - 13 GB of free space on any drive.
  - Home Wi-Fi with both the phone and the computer connected to it.


THE FIRST TIME

1. Unpack the archive.
   Right-click it, choose "Extract All" and pick a drive with enough space.
   You get a folder such as C:\AI or D:\AI. The path may have only English
   letters. Program Files and the OneDrive folder will not do.
   Do not run the files from inside the archive, unpack it first.

2. Run install.bat (double-click).
   It downloads everything by itself, about 10 GB. When Windows asks for
   permission, press "Yes": this lets the phone reach the computer.
   Wait for the word "Готово" (Done). If the internet connection breaks,
   run install.bat again and it will go on from the same place.

   If Windows shows a blue window "Windows protected your PC", press
   "More info", then "Run anyway".

3. Run start-ai.bat.
   Wait for "ИИ работает" (The AI is working). Keep the window open while
   you read: closing it turns the AI off.

4. Take the phone.
   Connect it to the home Wi-Fi, open Settings in the app, then "AI on the
   computer", and press "Find the computer". If it is not found, type the address from the start-ai window. It looks like
   192.168.1.20.

Done. Select a phrase on any page and press "Explain".


EVERY DAY

  Run start-ai.bat and keep the window open. Nothing else is needed.


AWAY FROM HOME (optional, once)

1. Close the start-ai window. If the computer uses a VPN, turn it off.

2. Run away.bat.
   The Tailscale site opens. Sign in, for example with Google, and press
   Connect. It is free. If the site asks to allow Funnel, agree.
   Answer "Yes" to Windows. Wait for the word "Готово" (Done).

3. Run start-ai.bat again.
   Wait for the word "проверено" (checked). The first time it can take
   about ten minutes.

4. At home, on Wi-Fi, open Settings, "AI on the computer" in the app. In a few
   seconds it says "Works away from home too".

Nothing has to be installed on the phone. The computer at home must be on,
with the start-ai window open.


IF IT DOES NOT WORK

The phone cannot find the computer.
  Check that the phone is on the home Wi-Fi (a guest network will not do)
  and that the start-ai window is open. Turn off the VPN on both. Run
  allow-phone.bat and answer "Yes".

A plain voice reads instead of the natural one.
  Run install.bat again: it downloads the missing voices. Then run
  allow-phone.bat.


A NEW VERSION OF THE ARCHIVE

  Close start-ai and unpack the archive into the same place, replacing the
  files. Then run install.bat: it downloads only what is missing.


HOW TO REMOVE EVERYTHING

  Close start-ai and delete the AI folder. The model, the voices and the
  settings are all inside it. The rules that begin with "Learn Language
  Browser" stay in the Windows firewall, and you can delete them too.
