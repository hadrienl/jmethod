#!/usr/bin/env bash
# Version des installeurs : X.Y.Z tiré de l’étiquette desktop-vX.Y.Z, sinon entrée Store ou 1.0.0.
# macOS refuse une version dont le premier nombre est 0.
set -euo pipefail
version=${DESKTOP_STORE_VERSION:-1.0.0}
if [[ "${GITHUB_REF:-}" == refs/tags/desktop-v* ]]; then version="${GITHUB_REF#refs/tags/desktop-v}"; fi
if [[ ! "$version" =~ ^[1-9][0-9]{0,4}\.(0|[1-9][0-9]{0,4})\.(0|[1-9][0-9]{0,4})$ ]]; then
  echo "Version invalide « $version » : attendu X.Y.Z avec X ≥ 1" >&2
  exit 1
fi
IFS=. read -r major minor patch <<< "$version"
if (( major > 65535 || minor > 65535 || patch > 65535 )); then
  echo "Version invalide « $version » : chaque composant doit être ≤ 65535" >&2
  exit 1
fi
echo "$version"
