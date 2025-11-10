#!/bin/sh

#
# Build and extract the Starlark interpreter from the Bazel source, and put the compiled classes
# in the maven build directory. Optionally deploy to a remote Maven repository.
#
# Usage:
#   ./extract_starlark.sh <BAZEL_HASH> [--deploy] [--repository-id <ID>] [--repository-url <URL>]
#
# Examples:
#   ./extract_starlark.sh abc123def
#   ./extract_starlark.sh abc123def --deploy --repository-id nexus-releases --repository-url https://nexus.example.com/repository/maven-releases/
#

set -e  # Exit on error (removed -x for cleaner output; add back for debugging)

cd "$(dirname "$(readlink -f "$0")")"

BAZEL_CMD=${BAZEL_CMD:-bazel}

# -------------------------------------------------------------------------
# Parse Arguments
# -------------------------------------------------------------------------
BAZEL_HASH=""
DEPLOY_MODE=false
REPOSITORY_ID=""
REPOSITORY_URL=""

while [ $# -gt 0 ]; do
  case "$1" in
    --deploy)
      DEPLOY_MODE=true
      shift
      ;;
    --repository-id)
      REPOSITORY_ID="$2"
      shift 2
      ;;
    --repository-url)
      REPOSITORY_URL="$2"
      shift 2
      ;;
    *)
      if [ -z "$BAZEL_HASH" ]; then
        BAZEL_HASH="$1"
        shift
      else
        echo "Unknown argument: $1" >&2
        exit 1
      fi
      ;;
  esac
done

# -------------------------------------------------------------------------
# Validate Required Tools
# -------------------------------------------------------------------------
if ! $BAZEL_CMD --version > /dev/null 2>&1; then
  echo 'ERROR: Bazel does not seem installed' >&2
  exit 1
fi

if ! unzip -v > /dev/null 2>&1; then
  echo 'ERROR: unzip does not seem installed' >&2
  exit 1
fi

if ! mvn -v > /dev/null 2>&1; then
  echo 'ERROR: Maven (mvn) does not seem installed' >&2
  exit 1
fi

# -------------------------------------------------------------------------
# Validate Arguments
# -------------------------------------------------------------------------
if [ -z "$BAZEL_HASH" ]; then
  echo 'ERROR: Missing bazel hash argument' >&2
  echo 'Usage: ./extract_starlark.sh <BAZEL_HASH> [--deploy] [--repository-id <ID>] [--repository-url <URL>]' >&2
  exit 1
fi

if [ "$DEPLOY_MODE" = true ]; then
  if [ -z "$REPOSITORY_ID" ]; then
    echo 'ERROR: --deploy requires --repository-id' >&2
    exit 1
  fi
  if [ -z "$REPOSITORY_URL" ]; then
    echo 'ERROR: --deploy requires --repository-url' >&2
    exit 1
  fi

  # Validate URL format
  case "$REPOSITORY_URL" in
    http://*|https://*)
      ;;
    *)
      echo 'ERROR: --repository-url must start with http:// or https://' >&2
      exit 1
      ;;
  esac

  echo "==> Deployment enabled: $REPOSITORY_ID @ $REPOSITORY_URL"
fi

# -------------------------------------------------------------------------
# Build Starlark
# -------------------------------------------------------------------------
echo "==> Checking out Bazel commit: $BAZEL_HASH"
cd bazel
git submodule update --init --recursive
git fetch
git checkout "$BAZEL_HASH" -f

echo "==> Building Starlark with Bazel..."
$BAZEL_CMD build src/main/java/net/starlark/java/cmd:starlark --java_language_version=11

BUILD_DIR="../target/classes"
[ -d "$BUILD_DIR" ] && rm -r "$BUILD_DIR"
mkdir -p "$BUILD_DIR"

# -------------------------------------------------------------------------
# Install and Deploy JARs
# -------------------------------------------------------------------------
BAZEL_BIN="bazel-bin/src/main/java/net/starlark/java"
GROUP_ID="net.starlark"
VERSION="1.0.0-${BAZEL_HASH}"

for jar in \
    "${BAZEL_BIN}/annot/libannot_sans_processor.jar" \
    "${BAZEL_BIN}/cmd/starlark.jar" \
    "${BAZEL_BIN}/eval/libeval.jar" \
    "${BAZEL_BIN}/spelling/libspelling.jar" \
    "${BAZEL_BIN}/syntax/libsyntax.jar"; do
  if [ ! -f "$jar" ]; then
    echo "ERROR: JAR not found: $jar" >&2
    exit 1
  fi

  ARTIFACT_ID=$(basename "$(dirname "$jar")")

  echo "==> Installing: ${GROUP_ID}:${ARTIFACT_ID}:${VERSION}"

  mvn install:install-file \
    -Dfile="$jar" \
    -DgroupId="${GROUP_ID}" \
    -DartifactId="${ARTIFACT_ID}" \
    -Dversion="${BAZEL_HASH}" \
    -Dpackaging=jar \
    -DgeneratePom=true \
    -DcreateChecksum=true \
    -B -q || {
      echo "ERROR: Failed to install $jar" >&2
      exit 1
    }

  if [ "$DEPLOY_MODE" = true ]; then
    echo "==> Deploying: ${GROUP_ID}:${ARTIFACT_ID}:${BAZEL_HASH} to ${REPOSITORY_ID}"
    pwd
         mvn deploy:deploy-file \
      -Dfile="$jar" \
      -DgroupId="${GROUP_ID}" \
      -DartifactId="${ARTIFACT_ID}" \
      -Dversion="${BAZEL_HASH}" \
      -Dpackaging=jar \
      -DgeneratePom=true \
      -DcreateChecksum=true \
      -Durl="${REPOSITORY_URL}" \
      -DrepositoryId="${REPOSITORY_ID}" \
      -s ../maven-settings.xml \
      -B -q || {
        echo "ERROR: Failed to deploy $jar to ${REPOSITORY_URL}" >&2
        exit 1
      }
  fi
done

echo ""
echo "========================================="
echo "SUCCESS: All operations completed"
echo "========================================="
echo "  Group ID:  ${GROUP_ID}"
echo "  Version:   ${VERSION}"
echo "  Artifacts: $(echo "$JAR_LIST" | wc -l | tr -d ' ')"
if [ "$DEPLOY_MODE" = true ]; then
  echo "  Deployed:  ${REPOSITORY_URL}"
fi
echo "========================================="
