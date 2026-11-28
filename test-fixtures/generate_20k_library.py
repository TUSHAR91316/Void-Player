#!/usr/bin/env python3
"""Generates a deterministic 20,000-track synthetic library fixture for v2.5 benchmarks."""
import json
import sys

GENRES = ["Electronic", "Synthwave", "Rock", "Ambient", "Lo-Fi", "Jazz", "Metal", "Pop", "Classical", "Indie Folk"]
ARTISTS = ["Télépopmusik", "Møme", "Kavinsky", "Ólafur Arnalds", "Bonobo", "Nils Frahm", "Sigur Rós", "Khruangbin", "Deftones", "Phoenix"]
ALBUMS = ["Chronicle", "Énergie", "Nocturne", "Mirage", "Odyssey", "Solstice", "Resonance", "Horizons", "Pulse", "Eclipse"]


def generate(count: int = 20_000):
    return [
        {
            "id": i + 1,
            "title": f"Track {i + 1} - Café Lumière" if i % 7 == 0 else f"Track {i + 1} Midnight Drift",
            "artist": ARTISTS[i % len(ARTISTS)],
            "album": ALBUMS[(i // len(ARTISTS)) % len(ALBUMS)],
            "durationMs": 150_000 + (i % 180) * 1000,
            "genre": GENRES[i % len(GENRES)],
            "bpm": 70 + (i % 90),
            "isFavorite": (i % 20 == 0),
        }
        for i in range(count)
    ]


if __name__ == "__main__":
    out_path = sys.argv[1] if len(sys.argv) > 1 else "test-fixtures/library-20k.json"
    tracks = generate()
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(tracks, f)
    print(f"Wrote {len(tracks)} tracks to {out_path}")
