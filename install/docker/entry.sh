#!/bin/bash

set -e

ue=$(id -u)
echo "Docker USER id: $ue"
echo "Docker PUID env: $PUID"
ge=$(id -g)
echo "Docker USER group: $ge"
echo "Docker PGID env: $PGID"

# Log whether the application user can use a media folder. Never fails: a folder that cannot
# be read or written is reported, and the application starts anyway.
# $1 folder, $2 what does not work without read access, $3 the same for write access
check_folder() {
  if ! { "${as_user[@]}" test -r "$1" && "${as_user[@]}" test -x "$1"; }; then
    echo "Folder $1 is not readable by UID $check_uid (GID $check_gid): $2"
  fi
  if ! "${as_user[@]}" test -w "$1"; then
    echo "Folder $1 is not writable by UID $check_uid (GID $check_gid): $3"
  fi
}

check_media_folders() {
  check_folder "$AIRSONIC_DIR/music" "the library cannot be scanned." "saving cover art, editing tags and uploads will fail."
  check_folder "$AIRSONIC_DIR/playlists" "playlists cannot be imported." "playlists cannot be exported."
  check_folder "$AIRSONIC_DIR/podcasts" "downloaded episodes cannot be played." "episodes cannot be downloaded."
}

# Ensure data directories exist and are writable (runs as root before gosu)
if [ "$ue" = '0' ]; then
  mkdir -p $AIRSONIC_DIR/airsonic/transcode $AIRSONIC_DIR/music $AIRSONIC_DIR/playlists $AIRSONIC_DIR/podcasts
  [[ ! -f $AIRSONIC_DIR/airsonic/transcode/ffmpeg ]] && ln -fs /usr/bin/ffmpeg $AIRSONIC_DIR/airsonic/transcode/ffmpeg
  [[ ! -f $AIRSONIC_DIR/airsonic/transcode/lame ]] && ln -fs /usr/bin/lame $AIRSONIC_DIR/airsonic/transcode/lame
fi

if [ $ue != '0' ] || [ $ge != '0' ]; then
  # specified from USER directive, run as is: nothing can be chowned, only checked
  check_uid=$ue
  check_gid=$ge
  as_user=()
  if [ "${CHOWN_MEDIA,,}" = 'true' ]; then
    echo "CHOWN_MEDIA is ignored: the container was started with a fixed user."
  fi
  check_media_folders
  run.sh "$@"
else
  # No USER specified, guaranteed to be root
  gn=$(getent group $PGID | cut -d":" -f1)
  if [ -z $gn ]; then
    # group doesn't exist, create it
    gn=ag
    groupadd -r -g $PGID $gn
  fi
  un=$(getent passwd $PUID | cut -d":" -f1)
  if [ -z $un ]; then
    # user doesn't exist, create it
    un=au
    useradd -r -u $PUID $un
  fi
  # add user to group
  usermod -g $gn $un
  # keep the supplementary groups the container was started with (group_add, --group-add):
  # gosu takes them from the group database, so make the user a member of each.
  # Not for root (PUID 0), which stays as it was.
  for sg in $(id -G); do
    if [ "$PUID" = '0' ] || [ "$sg" = '0' ] || [ "$sg" = "$PGID" ]; then
      continue
    fi
    sgn=$(getent group "$sg" | cut -d":" -f1)
    if [ -z "$sgn" ]; then
      # group doesn't exist, create it
      sgn="sg$sg"
      groupadd -g "$sg" "$sgn"
    fi
    usermod -a -G "$sgn" "$un"
    echo "Docker supplementary group: $sg ($sgn)"
  done
  # chown the application's own data directory to target user
  chown -R $PUID:$PGID $AIRSONIC_DIR/airsonic 2>/dev/null || true
  # music, playlists and podcasts belong to the user and are left as they are, unless
  # CHOWN_MEDIA asks for the old behaviour or a folder was just created for a new volume
  if [ "${CHOWN_MEDIA,,}" = 'true' ] && [ "$PUID" = '0' ]; then
    echo "CHOWN_MEDIA is ignored: the application runs as root."
  elif [ "${CHOWN_MEDIA,,}" = 'true' ]; then
    if chown -R "$PUID:$PGID" "$AIRSONIC_DIR/music" "$AIRSONIC_DIR/playlists" "$AIRSONIC_DIR/podcasts" 2>/dev/null; then
      echo "CHOWN_MEDIA is set: ownership of $AIRSONIC_DIR/music, $AIRSONIC_DIR/playlists and $AIRSONIC_DIR/podcasts set to $PUID:$PGID, including all files."
    else
      echo "CHOWN_MEDIA is set, but the ownership of $AIRSONIC_DIR/music, $AIRSONIC_DIR/playlists and $AIRSONIC_DIR/podcasts could not be changed completely."
    fi
  else
    for mf in "$AIRSONIC_DIR/music" "$AIRSONIC_DIR/playlists" "$AIRSONIC_DIR/podcasts"; do
      if [ "$(stat -c %u "$mf" 2>/dev/null)" = '0' ] && [ -z "$(ls -A "$mf" 2>/dev/null)" ] \
          && [ "$(stat -c %u:%g "$mf" 2>/dev/null)" != "$PUID:$PGID" ]; then
        if chown "$PUID:$PGID" "$mf" 2>/dev/null; then
          echo "Folder $mf is new (empty, owned by root): ownership set to $PUID:$PGID."
        else
          echo "Folder $mf is new (empty, owned by root), but its ownership could not be changed."
        fi
      fi
    done
  fi
  check_uid=$PUID
  check_gid=$PGID
  as_user=(gosu "$un")
  check_media_folders
  # execute as user
  exec gosu $un run.sh "$@"
fi
