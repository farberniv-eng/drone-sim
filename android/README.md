# סימולטור רחפן לאנדרואיד

The simulator (`assets/sim.html`) in a full screen app that also reads DJI RC-N remotes through their upper USB-C socket, with the original phone cable.
It only listens to the remote and sends nothing to it.
Photos and films from the game go into the gallery of the phone, album `DCIM/DroneSim` (`Shelf.java`).

Build: `ANDROID_HOME=… ./build.sh`. The layout of the stick packet was checked against
[RC-N3-Android-Bluetooth-Gamepad](https://github.com/SamYunquChen/RC-N3-Android-Bluetooth-Gamepad) (MIT). Not affiliated with DJI.
