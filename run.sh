#!/bin/bash
# Host side (Git Bash). Creates the builder container if needed, then runs bootstrap.sh in it.
# Deliberately an ordinary container: Termux's run-docker.sh wants CAP_SYS_ADMIN and --privileged.
set -euo pipefail
export MSYS_NO_PATHCONV=1
HERE=$(cd "$(dirname "$0")" && { pwd -W 2>/dev/null || pwd; })
IMAGE=ghcr.io/termux/package-builder:latest
NAME=cdxlab-builder

if ! docker container inspect "$NAME" >/dev/null 2>&1; then
    docker pull -q "$IMAGE"
    docker volume create --label scratch=cdxlab cdxlab-work >/dev/null
    docker run -d --init --name "$NAME" --label scratch=cdxlab --cpus 5 \
        -v cdxlab-work:/home/builder/termux-packages "$IMAGE" sleep infinity >/dev/null
    docker exec -u root "$NAME" chown builder:builder /home/builder/termux-packages
fi
docker start "$NAME" >/dev/null
docker cp "$HERE/bootstrap.sh" "$NAME:/home/builder/bootstrap.sh"
if docker exec "$NAME" pgrep -f "[b]uild-bootstraps.sh" >/dev/null; then
    echo "bootstrap compile already running"
else
    # Detached, so the compile keeps going if this shell or session ends.
    docker exec "$NAME" rm -f /home/builder/bootstrap.exit
    docker exec -d -e ARCH="${ARCH:-aarch64}" "$NAME" bash -c '
        bash /home/builder/bootstrap.sh > /home/builder/bootstrap.log 2>&1
        echo $? > /home/builder/bootstrap.exit'
fi
# Waiting here is only for the notification; stopping it leaves the compile running.
docker exec "$NAME" bash -c '
    while [ ! -f /home/builder/bootstrap.exit ]; do sleep 30; done
    tail -n 40 /home/builder/bootstrap.log
    exit "$(cat /home/builder/bootstrap.exit)"'
