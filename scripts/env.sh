# Source this before running Gradle or adb:  source scripts/env.sh
# Points at the self-contained toolchain folder. Nothing is installed system-wide.
export THEMIS_TOOLCHAIN="${THEMIS_TOOLCHAIN:-$HOME/themis-toolchain}"
export JAVA_HOME="$THEMIS_TOOLCHAIN/jdk/Contents/Home"
export ANDROID_HOME="$THEMIS_TOOLCHAIN/sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
