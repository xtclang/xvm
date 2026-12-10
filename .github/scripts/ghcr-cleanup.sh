#!/usr/bin/env bash
#
# Delete old images from a GHCR container package, never a release's image and never latest.
#
# GHCR names each version of a container package by its digest; its tags are metadata. (That is why
# actions/delete-package-versions, which matches its ignore-versions pattern against the name, deleted
# the 0.5.0 release images.) An image is a root, a multi-platform index or a single image, or a child,
# one architecture's image that an index names. Kept are:
#
#   - every version with a protected tag: latest, latest-<arch>, or one that starts with a version
#     number (0.5.0, 0.5.0-amd64, 0.5.1-SNAPSHOT),
#   - the <keep> newest tagged roots, and
#   - every child of a kept root.
#
# Everything else is deleted: older commit and branch images, and untagged ones whose tags a newer
# image took. The script stops before deleting anything when it cannot read the listing or a manifest.
#
# Usage: ghcr-cleanup.sh <org> <package> [<keep>, default 10]
#        DRY_RUN=true lists what it would delete and deletes nothing.
#
# Needs gh (authenticated; a deletion needs delete rights on the package), curl and jq. It reads the
# manifests anonymously, so the package must be public.
#
set -euo pipefail

ORG=$1
PACKAGE=$2
KEEP=${3:-10}
PROTECTED='^(latest|[0-9]+\.[0-9]+\.[0-9]+)'
# the endpoints actions/delete-package-versions used, which work with a workflow's GITHUB_TOKEN
API="/users/$ORG/packages/container/$PACKAGE/versions"
ACCEPT='application/vnd.oci.image.index.v1+json, application/vnd.docker.distribution.manifest.list.v2+json, application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json'

VERSIONS=$(gh api --paginate "$API?per_page=100" \
    --jq '.[] | {id, digest: .name, created: .created_at, tags: .metadata.container.tags}' | jq -s .)
TOTAL=$(jq length <<< "$VERSIONS")
if [ "$TOTAL" -eq 0 ]; then
    echo "::error::Listed no versions of $ORG/$PACKAGE"
    exit 1
fi

# each version's children: the digests its index names, none for a single image
TOKEN=$(curl -fsS "https://ghcr.io/token?scope=repository:$ORG/$PACKAGE:pull" | jq -er .token)
CHILDREN='{}'
for digest in $(jq -r '.[].digest' <<< "$VERSIONS"); do
    MANIFEST=$(curl -fsS -H "Authorization: Bearer $TOKEN" -H "Accept: $ACCEPT" \
        "https://ghcr.io/v2/$ORG/$PACKAGE/manifests/$digest")
    CHILDREN=$(jq -c --arg d "$digest" --argjson m "$MANIFEST" '. + {($d): [$m.manifests[]?.digest]}' <<< "$CHILDREN")
done

DELETE=$(jq -c --argjson children "$CHILDREN" --arg protected "$PROTECTED" --argjson keep "$KEEP" '
    def protected: any(.tags[]; test($protected));
    ([$children[][]] | unique) as $allChildren
    | map(select(.digest | IN($allChildren[]) | not)) as $roots
    | ($roots | map(select(protected))) as $protectedRoots
    | ($roots | map(select((.tags | length > 0) and (protected | not))) | sort_by(.created) | reverse | .[:$keep]) as $newest
    | [($protectedRoots + $newest)[].digest | ., ($children[.] // [])[]] as $kept
    | map(select((protected | not) and (.digest | IN($kept[]) | not)))
' <<< "$VERSIONS")

# no protected version may be among them, whatever the selection above does
if jq -e --arg protected "$PROTECTED" 'any(.[]; any(.tags[]; test($protected)))' <<< "$DELETE" > /dev/null; then
    echo "::error::Refusing to delete a version with a protected tag"
    exit 1
fi

COUNT=$(jq length <<< "$DELETE")
echo "Protected: $(jq -r --arg protected "$PROTECTED" '[.[].tags[] | select(test($protected))] | join(", ")' <<< "$VERSIONS")"
echo "Keeping $((TOTAL - COUNT)) of $TOTAL versions; deleting $COUNT:"
jq -r '.[] | "  \(.created) \(.digest[0:19]) \(if .tags == [] then "(untagged)" else .tags | join(",") end)"' <<< "$DELETE"
if [ "${DRY_RUN:-false}" = true ]; then
    echo "Dry run: deleted nothing"
    exit 0
fi
for id in $(jq -r '.[].id' <<< "$DELETE"); do
    gh api -X DELETE "$API/$id" --silent
done
echo "Deleted $COUNT versions"
