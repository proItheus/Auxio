{
  pkgs ? import <nixpkgs> { config.android_sdk.accept_license = true; config.allowUnfree=true;},
}:

let
  # androidEnv = pkgs.callPackage "${pkgs.path}/pkgs/development/mobile/androidenv" {
  #   inherit pkgs;
  #   licenseAccepted = true;   # express consent to SDK EULAs
  # };

  sdk = pkgs.androidenv.composeAndroidPackages {
    # --- the three flags that keep emulator/system images out ---
    includeEmulator = false;
    includeSystemImages = false;
    includeNDK = true; # set true only if you need C/C++ (ndk-build)

    # API levels your app targets; "latest" works too
    platformVersions = [ "36" ];
    buildToolsVersions = [ "35.0.0" ]; # match your build.gradle
  };
  android_home = "${sdk.androidsdk}/libexec/android-sdk";
in
pkgs.mkShell {
  packages = [
    sdk.androidsdk
    sdk.platform-tools # adb, fastboot — the real-device tools
  ];

  JAVA_HOME = pkgs.jdk.home;
  ANDROID_HOME = android_home;

  shellHook = ''
    # Android Studio/Gradle pick up the SDK from here
    cat > local.properties <<EOF
    sdk.dir=${android_home}
    EOF
  '';
}
