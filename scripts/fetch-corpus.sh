#!/usr/bin/env bash
# Downloads public-domain books from Project Gutenberg into ./corpus (about 30 MB of text).
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p corpus
# id:name
BOOKS="1342:Pride and Prejudice|11:Alice in Wonderland|84:Frankenstein|1661:Sherlock Holmes|2701:Moby Dick|98:A Tale of Two Cities|345:Dracula|1232:The Prince|174:The Picture of Dorian Gray|76:Huckleberry Finn|1400:Great Expectations|2600:War and Peace|135:Les Miserables|1184:The Count of Monte Cristo|2554:Crime and Punishment|100:Complete Works of Shakespeare|1727:The Odyssey|996:Don Quixote|2852:The Hound of the Baskervilles|1260:Jane Eyre|768:Wuthering Heights|1399:Anna Karenina|120:Treasure Island|219:Heart of Darkness|36:The War of the Worlds|35:The Time Machine|43:Jekyll and Hyde|1080:A Modest Proposal|16328:Beowulf|2814:Dubliners|158:Emma|161:Sense and Sensibility|1998:Thus Spake Zarathustra|3207:Leviathan|5200:Metamorphosis|1497:The Republic|205:Walden|215:The Call of the Wild|74:Tom Sawyer|829:Gullivers Travels"
IFS='|' read -ra LIST <<< "$BOOKS"
for entry in "${LIST[@]}"; do
  id="${entry%%:*}"; name="${entry#*:}"
  out="corpus/${id}.txt"
  if [ ! -s "$out" ]; then
    echo "Downloading $name"
    curl -s -m 60 -o "$out" "https://www.gutenberg.org/cache/epub/${id}/pg${id}.txt" || true
    # first line of the file becomes the title used by the indexer
    if [ -s "$out" ]; then printf '%s\n' "$name" | cat - "$out" > "$out.tmp" && mv "$out.tmp" "$out"; fi
  fi
done
du -sh corpus
