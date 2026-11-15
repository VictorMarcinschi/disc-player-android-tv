#!/usr/bin/env bash
# Builds a small library of fictional demo discs for screenshots: no third-party content.
#   tools/demo/make_discs.sh <out-dir>
# Needs ffmpeg, dvdauthor (spumux) and Python with Pillow; macOS (hdiutil, system fonts).
#  - Paper Planes: a playable DVD image with a menu (dvdauthor).
#  - Coastline Season 2 Disc 1: MakeMKV-style folder, 4 episodes with 3 audio tracks and chapters.
#  - Northern Lights (UHD), The Clockmaker, Harbor Lane S1 D1/D2 (Blu-ray), Moonfield, Saltwater (DVD):
#    disc structure and artwork only, to fill the library rows (they don't play).
set -euo pipefail
OUT="${1:?output directory}"
HERE="$(cd "$(dirname "$0")" && pwd)"
ART="$OUT/.art"; WORK="$OUT/.work"
mkdir -p "$ART" "$WORK" "$OUT/Movies" "$OUT/TV Shows"
python3 -I "$HERE/make_art.py" "$ART" >/dev/null

# ---- Coastline: 4 episodes as MakeMKV title_tNN.mkv files ----
COAST="$OUT/TV Shows/COASTLINE_S2_D1"; mkdir -p "$COAST"
cp "$ART/coastline-poster.jpg" "$COAST/poster.jpg"; cp "$ART/coastline-fanart.jpg" "$COAST/fanart.jpg"
lengths=(552 545 570 558)
for i in ${COAST_EPISODES-0 1 2 3}; do   # COAST_EPISODES="" skips them (faster reruns)
  len=${lengths[$i]}; meta="$WORK/ch$i.txt"
  { echo ";FFMETADATA1"; for c in 0 1 2 3; do
      echo "[CHAPTER]"; echo "TIMEBASE=1/1000"; echo "START=$((c * len * 250))"; echo "END=$(((c + 1) * len * 250))"; echo "title=Part $((c + 1))"; done; } > "$meta"
  ffmpeg -y -loglevel error -loop 1 -framerate 25 -i "$ART/coastline-ep$((i + 1)).png" \
    -f lavfi -i "anullsrc=r=48000:cl=5.1" -f lavfi -i "anullsrc=r=48000:cl=stereo" -i "$meta" \
    -t "$len" -map 0:v -map 1:a -map 2:a -map 1:a -map_metadata 3 \
    -c:v libx264 -preset ultrafast -tune stillimage -crf 30 -pix_fmt yuv420p \
    -c:a:0 ac3 -b:a:0 384k -c:a:1 aac -b:a:1 96k -c:a:2 ac3 -b:a:2 384k \
    -metadata:s:a:0 language=eng -metadata:s:a:0 title="English" \
    -metadata:s:a:1 language=eng -metadata:s:a:1 title="Commentary" \
    -metadata:s:a:2 language=fre -metadata:s:a:2 title="Français" \
    -metadata title="Coastline S2 Episode $((i + 1))" "$COAST/title_t0$i.mkv"
done

# ---- Paper Planes: DVD with a menu ----
DVD="$WORK/dvd"; rm -rf "$DVD"; mkdir -p "$DVD"
ffmpeg -y -loglevel error -loop 1 -framerate 25 -i "$ART/paper_planes-film.png" -f lavfi -i "anullsrc=r=48000:cl=stereo" \
  -t 200 -target pal-dvd -aspect 4:3 "$WORK/film.mpg"
ffmpeg -y -loglevel error -loop 1 -framerate 25 -i "$ART/menu-bg.png" -f lavfi -i "anullsrc=r=48000:cl=stereo" \
  -t 8 -target pal-dvd -aspect 4:3 "$WORK/menu-raw.mpg"
buttons=""; n=0
while read -r x0 y0 x1 y1; do
  n=$((n + 1)); nav=""
  [[ $n -gt 1 ]] && nav+=" up=\"$((n - 1))\""
  [[ $n -lt 3 ]] && nav+=" down=\"$((n + 1))\""
  buttons+="<button name=\"$n\" x0=\"$x0\" y0=\"$y0\" x1=\"$x1\" y1=\"$y1\"$nav/>"
done < "$ART/menu-buttons.txt"
cat > "$WORK/spumux.xml" <<XML
<subpictures><stream>
  <spu start="00:00:00.00" force="yes" image="$ART/menu-normal.png" highlight="$ART/menu-highlight.png"
       select="$ART/menu-select.png">$buttons</spu>
</stream></subpictures>
XML
VIDEO_FORMAT=PAL spumux "$WORK/spumux.xml" < "$WORK/menu-raw.mpg" > "$WORK/menu.mpg" 2>/dev/null
cat > "$WORK/dvd.xml" <<XML
<dvdauthor dest="$DVD">
  <vmgm><fpc>jump titleset 1 menu;</fpc></vmgm>
  <titleset>
    <menus><pgc>
      <button>jump title 1;</button>
      <button>jump title 1 chapter 2;</button>
      <button>jump title 1 chapter 3;</button>
      <vob file="$WORK/menu.mpg" pause="inf"/>
    </pgc></menus>
    <titles><pgc>
      <vob file="$WORK/film.mpg" chapters="0,1:00,2:00"/>
      <post>call menu;</post>
    </pgc></titles>
  </titleset>
</dvdauthor>
XML
VIDEO_FORMAT=PAL dvdauthor -x "$WORK/dvd.xml" 2>/dev/null
rm -f "$OUT/Movies/PAPER_PLANES.iso"
hdiutil makehybrid -quiet -udf -iso -udf-volume-name PAPER_PLANES -iso-volume-name PAPER_PLANES \
  -o "$OUT/Movies/PAPER_PLANES.iso" "$DVD"
cp "$ART/paper_planes-poster.jpg" "$OUT/Movies/PAPER_PLANES.jpg"
cp "$ART/paper_planes-fanart.jpg" "$OUT/Movies/PAPER_PLANES-fanart.jpg"

# ---- Library fillers: structure + artwork only ----
fake_bd() {  # dir version java title art
  local d="$1"; mkdir -p "$d/BDMV/META/DL" "$d/BDMV/PLAYLIST" "$d/BDMV/STREAM"
  { printf 'INDX%s' "$2"; head -c 112 /dev/zero; } > "$d/BDMV/index.bdmv"
  if [[ "$3" == java ]]; then mkdir -p "$d/BDMV/JAR"; : > "$d/BDMV/JAR/00000.jar"; fi
  printf '<?xml version="1.0" encoding="utf-8"?>\n<disclib><di:discinfo xmlns:di="urn:BDA:bdmv;discinfo"><di:title><di:name>%s</di:name></di:title></di:discinfo></disclib>\n' "$4" > "$d/BDMV/META/DL/bdmt_eng.xml"
  cp "$ART/$5-poster.jpg" "$d/poster.jpg"; cp "$ART/$5-fanart.jpg" "$d/fanart.jpg"
}
fake_bd "$OUT/Movies/NORTHERN_LIGHTS" 0300 java "Northern Lights" northern_lights
fake_bd "$OUT/Movies/THE_CLOCKMAKER" 0200 hdmv "The Clockmaker" clockmaker
fake_bd "$OUT/TV Shows/HARBOR_LANE_S1_D1" 0200 java "Harbor Lane S1 D1" harbor_lane
fake_bd "$OUT/TV Shows/HARBOR_LANE_S1_D2" 0200 java "Harbor Lane S1 D2" harbor_lane
for name in moonfield saltwater; do
  d="$OUT/Movies/$(echo $name | tr a-z A-Z)"; mkdir -p "$d"; cp -R "$DVD/VIDEO_TS" "$d/"
  cp "$ART/$name-poster.jpg" "$d/poster.jpg"; cp "$ART/$name-fanart.jpg" "$d/fanart.jpg"
done
rm -rf "$WORK"
echo "Demo library in $OUT"
