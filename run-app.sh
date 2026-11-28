#!/bin/bash
# Host side (Git Bash). Builds the test APK in the existing builder container.
set -euo pipefail
export MSYS_NO_PATHCONV=1
HERE=$(cd "$(dirname "$0")" && { pwd -W 2>/dev/null || pwd; })
NAME=cdxlab-builder

docker start "$NAME" >/dev/null
docker cp "$HERE/build-app.sh" "$NAME:/home/builder/build-app.sh"
if docker exec "$NAME" pgrep -f "[b]uild-app.sh" >/dev/null; then
    echo "app build already running"
else
    # Detached, so the build keeps going if this shell or session ends.
    docker exec "$NAME" rm -f /home/builder/app.exit
    docker exec -d -e ARCH="${ARCH:-aarch64}" "$NAME" bash -c '
        bash /home/builder/build-app.sh > /home/builder/app.log 2>&1
        echo $? > /home/builder/app.exit'
fi
# Waiting here is only for the notification; stopping it leaves the build running.
docker exec "$NAME" bash -c '
    while [ ! -f /home/builder/app.exit ]; do sleep 15; done
    tail -n 60 /home/builder/app.log
    exit "$(cat /home/builder/app.exit)"'
