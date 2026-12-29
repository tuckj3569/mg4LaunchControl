<div align="center">

<img src="docs/launch-control/start-up.gif" width="480" alt="MG4 Launch Control starting up">

# MG4 Launch Control

**A 3D home screen for the MG4, with your car in the middle of it.**

</div>

![The launch view: the car squats as it pulls away and dives as it brakes](docs/launch-control/launch.gif)

MG4 Launch Control replaces the home screen of the MG4's 1920 × 720 display with one live 3D scene. The car on the screen does what yours does: its wheels turn at your speed, its indicators, brake lights and headlights follow the real ones, and the climate, charging, tyres, media and apps open around it.

It is a changed version of [**MG4Dash**](https://github.com/Skittle6938/MG4Dash) by Skittle6938, and would not exist without it. See [Credits](#credits-and-licence).

> [!WARNING]
> A personal project by an MG4 owner, not made or approved by MG or SAIC. It talks to the car's own systems: use it at your own risk, set it up while parked, and keep your eyes on the road.

## Navigation on the road, not in a box

![The next turn drawn on the road ahead of the car](docs/launch-control/navigation.gif)

With a route running in Android Auto through [MG4Link](https://github.com/Skittle6938/MG4Link), the next turn is drawn on the road in front of the car. The road bends with it, roundabouts show their exit, and the camera moves in as you get close. The street and distance sit beside the arrow; arrival time, distance left and the battery expected on arrival are at the top.

The arrow shows the kind of turn, not the road's exact shape.

## Launch view

Tap the car to change the camera: front, cruise, wheel and launch. In the launch view the body squats when you accelerate and dives when you brake, from the car's own speed, drawn a little larger than life.

![The four camera views](docs/launch-control/views.gif)

## Your car, your colours

![Different paints and wheels](docs/launch-control/colours.gif)

MG's colours, plus gold, chrome, galaxy, sunset, Miami, chameleon and more. Four sets of MG4 wheels, with or without the double spoiler, body-colour or black roof.

## See through it while it charges

![The X-ray car while charging](docs/launch-control/charging.gif)

The Energy drawer turns the car see-through: battery, motor, cables and suspension, with the charge flowing in. The charging current, charge limit, V2L, schedule, plug lock and battery heating are beside it.

## Climate on the dashboard

![The climate screen with air coming from the vents](docs/launch-control/climate.gif)

The air comes out of the vents you choose, warm or cool, as strong as the fan.

## Light by day, dark by night

| Dark | Light |
|---|---|
| ![Dark look](docs/launch-control/home.png) | ![Light look](docs/launch-control/light.png) |

It follows the car's lights and the sun, or stays on the one you pick.

## Buttons for the things you do most

![The Apps drawer with car buttons](docs/launch-control/apps.png)

Next to your apps: heated seats, drive mode, locks, rapid cool, rapid heat, clear windscreen, range saver, close up, turn off car and others. Unlocking the doors, releasing the charge plug and venting the windows ask for a second tap.

Most of the rest of MG4Dash is still there: radio and media, profiles, speed camera alerts, trip history, steering wheel shortcuts and nine languages. [Its manual](docs/mg4dash/README.md) covers those, and how to get the original MG home screen back.

*The pictures and clips above are the real app running in an emulator with a simulated car.*

## Status

- Made for the MG4 with the 1920 × 720 screen, and developed around one right-hand drive car. Firmware support comes from MG4Dash ([list](docs/mg4dash/README.md#before-you-install)); the 3D home has not been tried on all of them.
- The newest parts, such as navigation on the road, have been tested in the emulator and not yet on the road.
- There is no ready-made download here yet.
- It keeps MG4Dash's package name, so it installs in place of MG4Dash, not beside it.

## Build it

You need JDK 17 and the Android SDK.

```
./gradlew :app:assembleEmulatorDebug     # for an Android 9 emulator, 1920 x 720, with a simulated car
./gradlew :app:testEmulatorDebugUnitTest # the tests
./gradlew :app:assembleCarRelease        # for the car, to be signed
```

Signing and installing on the car work as for MG4Dash: see [its manual](docs/mg4dash/README.md#build-mg4dash-from-source). The simulated car is driven from adb: see [CarSimReceiver.kt](app/src/emulator/java/app/mg4dash/showroom/CarSimReceiver.kt).

## Credits and licence

**Built on [MG4Dash](https://github.com/Skittle6938/MG4Dash) by Skittle6938 and its contributors**, whose full history is kept in this repository. MG4 Launch Control is a modified version, changed since 25 December 2026: the 3D home, car, navigation, climate and Energy screens are new, and MG4Dash's card home was removed. Please report problems with this version [here](https://github.com/tuckj3569/mg4LaunchControl/issues), not to MG4Dash. If you find it useful, consider supporting [MG4Dash's author](https://ko-fi.com/skittle6938).

**The code** is free software under the [GNU General Public License v3](COPYING) or later, like MG4Dash, with no warranty. Parts come from [MG4Control](https://github.com/SliDeeN/MG4Control) ([notice](licenses/MG4Control-MIT.txt)) and [saic-python-client-ng](https://github.com/SAIC-iSmart-API/saic-python-client-ng) ([notice](licenses/saic-python-client-ng-MIT.txt)). MG4Dash's [other credits](docs/mg4dash/README.md#credits-support-and-licence), for maps, weather and speed camera data, apply here too.

**The 3D car** is not covered by the GPL, and may not be used commercially. Its body is not this project's own work: it is based on [2025 MG MG4](https://sketchfab.com/3d-models/2025-mg-mg4-glbmgmotorcommx-ee2e3b0e1a7b481cb2c08e6fc6d2ed9e) by **MattDoesBlender**, as adapted by **jamakr4** for the [MG4 360 Camera App](https://github.com/jamakr4/MG4-360-Camera-App). The X-ray insides, extra wheels, added lamps, opening doors and windows, paints and animations were made for this project on top of it. The whole car, and the pictures of it on this page, are under [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/): credit its authors, no commercial use, share changes under the same licence ([details](app/src/main/assets/showroom/car3d_licence.md)).

**The dashboard picture** on the climate screen was made with an AI image generator.

MG, MG4 and XPower are trademarks of their owners, used here only to say which car this is for.
