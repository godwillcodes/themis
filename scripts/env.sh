# Source this before running Gradle or adb:  source scripts/env.sh   (bash, zsh or sh)
# Points at the self-contained toolchain folder. Nothing is installed system-wide.
export THEMIS_TOOLCHAIN="${THEMIS_TOOLCHAIN:-$HOME/themis-toolchain}"
export JAVA_HOME="$THEMIS_TOOLCHAIN/jdk/Contents/Home"
export ANDROID_HOME="$THEMIS_TOOLCHAIN/sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"

# Find this file's own folder, however it was sourced.
if [ -n "${BASH_SOURCE:-}" ]; then
  _themis_env="$BASH_SOURCE"
elif [ -n "${ZSH_VERSION:-}" ]; then
  eval '_themis_env="${(%):-%x}"'
else
  _themis_env="$0"  # plain sh has no way to know; the hooks run from .githooks/, one level down too
fi
_themis_root=$(cd "$(dirname "$_themis_env")/.." 2>/dev/null && pwd -P)

# The safety hooks only work if Git is pointed at them. A fresh clone is not.
if [ -n "$_themis_root" ] \
  && [ "$(git -C "$_themis_root" config core.hooksPath 2>/dev/null)" = ".githooks" ]; then
  :
elif [ -n "$_themis_root" ] \
  && [ "$(cd "$(git -C "$_themis_root" rev-parse --show-toplevel 2>/dev/null)" 2>/dev/null && pwd -P)" = "$_themis_root" ] \
  && git -C "$_themis_root" config core.hooksPath .githooks; then
  echo "Pointed Git at the project's safety hooks (.githooks)."
else
  echo "Warning: could not point Git at the project's safety hooks. In the project folder run: git config core.hooksPath .githooks" >&2
fi
unset _themis_env _themis_root
