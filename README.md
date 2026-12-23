# NAS Anywhere

A small Android app for reaching the files on your home NAS from anywhere, without the
manufacturer's cloud and without opening ports on your router.

It was written for a first-generation **WD My Cloud**, which lost its cloud access when WD ended
support for My Cloud OS 3 in April 2022. It should work with any NAS or computer that shares files over
SMB 2 or 3 (ordinary Windows file sharing), but the My Cloud is the only one it has been tested with.

**What it does:** browse shares and folders, open files, save files to the phone, upload files and
create folders. It can't delete or rename anything on the NAS, and uploads never overwrite a file.

## How it connects

The app talks straight to the NAS. Away from home, [Tailscale](https://tailscale.com) (a private,
encrypted VPN) carries that traffic to a computer in your home, which passes it to the NAS.

```mermaid
flowchart LR
    subgraph away["Away from home"]
        phone["Android phone<br/>NAS Anywhere + Tailscale"]
    end
    subgraph home["Home network, e.g. 192.168.0.0/24"]
        helper["Always-on computer<br/>Tailscale subnet router"]
        nas[("NAS<br/>e.g. 192.168.0.206")]
    end
    phone <-->|"Encrypted Tailscale tunnel<br/>over the internet"| helper
    helper <-->|"File sharing (SMB)<br/>port 445"| nas
```

At home, on the same Wi-Fi as the NAS, no VPN is needed:

```mermaid
flowchart LR
    phone["Android phone<br/>NAS Anywhere"] <-->|"Home Wi-Fi<br/>SMB, port 445"| nas[("NAS")]
```

You use the same NAS address in both cases.

| Part | Job |
|---|---|
| NAS Anywhere | The app in this repository. Shows and transfers your files. |
| Tailscale on the phone | Gives the phone a private route into your home network. |
| Always-on computer | Runs Tailscale and forwards traffic to the NAS, which can't run Tailscale itself. A Mac mini, Raspberry Pi or spare PC works. |
| NAS | Needs no changes and no new software. |

## What you need

- An Android phone with Android 10 or newer
- A NAS with SMB 2 or 3 turned on, its IP address, and a user name and password for it
- A computer with [Android Studio](https://developer.android.com/studio), to build the app
- For access away from home: a Tailscale account, and a computer at home that stays on

## Step 1: Build and install the app

There is no ready-made download, so you build the app yourself.

1. Get the code: `git clone` this repository, or use **Code > Download ZIP** and unzip it.
2. Open the folder in Android Studio and wait for it to finish syncing. Install any SDK parts it asks for.
3. On the phone, [turn on USB debugging](https://developer.android.com/studio/debug/dev-options) and
   connect it to the computer.
4. Pick your phone at the top of Android Studio and press **Run**.

<details>
<summary>Building from the command line instead</summary>

Set `JAVA_HOME` to a JDK (17 or newer; Android Studio's `jbr` folder works) and `ANDROID_HOME` to your Android SDK. Then:

    ./gradlew assembleRelease        # macOS, Linux
    gradlew.bat assembleRelease      # Windows

    adb install -r app/build/outputs/apk/release/app-release.apk

The APK is signed with your computer's debug key. Android only accepts updates signed with the same
key, so build updates on the same computer or keep a private copy of `.android/debug.keystore`.
</details>

## Step 2: Connect at home

1. Connect the phone to the same network as the NAS.
2. Open NAS Anywhere and enter your NAS's IP address, replacing the example already there. Your router or the
   NAS dashboard shows the address.
3. Enter your NAS user name and password and tap **Connect**. Leaving the user name blank signs in as a guest.

Get this working before you set up remote access.

## Step 3: Connect from anywhere

**On the always-on computer at home:**

1. [Install Tailscale](https://tailscale.com/download) and sign in.
2. Share your home network. Use your own network range: if your NAS is `192.168.0.206`, the range is
   usually `192.168.0.0/24`.

   | System | Command |
   |---|---|
   | macOS | `/Applications/Tailscale.app/Contents/MacOS/Tailscale set --advertise-routes=192.168.0.0/24` |
   | Windows (as administrator) | `tailscale set --advertise-routes=192.168.0.0/24` |
   | Linux, Raspberry Pi | [Turn on IP forwarding](https://tailscale.com/docs/features/subnet-routers/how-to/setup) first, then `sudo tailscale set --advertise-routes=192.168.0.0/24` |

3. Stop the computer from going to sleep.

**In the [Tailscale admin page](https://login.tailscale.com/admin/machines):**

4. Next to that computer, choose **⋯ > Edit route settings**, tick your network range and save.
5. Choose **⋯ > Disable key expiry** as well, so the computer isn't signed out later.

**On the phone:**

6. Install Tailscale from the Play Store, sign in with the same account and turn it on.
7. Switch to mobile data or another Wi-Fi network and open NAS Anywhere.

It also helps to reserve the NAS's IP address in your router, so it doesn't change.

## Using the app

| To | Do this |
|---|---|
| Open a file | Tap it, then **Open**. The whole file downloads first, so large videos take a while. |
| Save a file to the phone | Tap it, then **Save to phone**, or press and hold it. It goes to `Downloads/NAS Anywhere`. |
| Upload | Open a folder and tap **Upload**. You can pick several files. |
| Create a folder | Menu (**⋮**) > **New folder** |
| Use another NAS or user | Menu (**⋮**) > **Sign out** |

Keep the app open during transfers. They may stop if you leave it.

## If something goes wrong

| Problem | Try this |
|---|---|
| "Can't reach the NAS" at home | Check the Wi-Fi, and that the NAS is on and its address hasn't changed. |
| "Can't reach the NAS" away from home | Check that Tailscale is on, the home computer is awake, and the route is approved (step 3, item 4). |
| Works on mobile data but not on some Wi-Fi | That Wi-Fi may use the same address range as your home. Stay on mobile data. |
| "Wrong user name or password" | Use a user from the NAS dashboard, not your WD or Tailscale account. |
| Android refuses to install an update | It was built on another computer. Uninstall the app first, then install again. |

## Security

- **Don't forward ports 80, 443 or 445 from your router to the NAS.** An old NAS without security updates
  shouldn't be reachable from the internet. Tailscale makes that unnecessary.
- The app saves your password on the phone, encrypted with a key held in the Android Keystore. It has no
  analytics or cloud service, and connects only to the address you enter.
- Tailscale encrypts traffic between the phone and your home computer. Inside your home network, file
  contents use ordinary SMB, which the app doesn't encrypt.
- Turn off public or guest access for private shares, and keep a second copy of important files.

## Tested so far

Tested with a first-generation WD My Cloud (firmware 04.06.00-111), a OnePlus 6T on Android 11 and a Mac mini
as the home computer.

| | Home Wi-Fi | Through Tailscale |
|---|---|---|
| Connect and list shares (as guest) | Works | Works |
| Save a file to the phone | Works | Not yet confirmed |
| Upload, create a folder | Works | Not yet confirmed |

Signing in with a password hasn't been confirmed yet.

## For developers

Kotlin with plain Android views, in three files under `app/src/main/java/app/nasanywhere`:

| File | Contents |
|---|---|
| `MainActivity.kt` | Screens, file transfers and error messages |
| `Nas.kt` | SMB connection, reconnecting, listing, download and upload |
| `Credentials.kt` | Saved login and password encryption |

SMB support comes from [smbj](https://github.com/hierynomus/smbj), and share listing from
[smbj-rpc](https://github.com/rapid7/smbj-rpc).

---

Released under the [MIT License](LICENSE). This is an independent project. It isn't affiliated with Western Digital or Tailscale.
