OPOS GPU Link - everything a computer needs is in this folder on the phone.

1. Plug the phone into the computer with a USB-C cable. On the phone, allow USB debugging
   for this computer (tick "Always allow").
2. Run the launcher for your computer once from this folder:
     Linux:   sh start-linux.sh
     Mac:     double-click start-mac.command
     Windows: double-click start-windows.bat
   Computers do not run programs from a phone on their own, so this first run is one click or command.
3. It copies what this computer needs into your user folder (no admin rights), starts GPU Link,
   and adds it to your login items. After that, plugging the phone in is enough.

It uses the NVIDIA GPU (CUDA) when there is one, else Apple Metal, else Vulkan, else the CPU,
and the NVIDIA Nemotron model in models/. Remove it with the launcher and --uninstall.
