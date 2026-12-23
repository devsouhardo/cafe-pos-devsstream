#!/usr/bin/env bash
# Runs the whole JVM suite again with every catalog id, category, promotion id and coupon code of
# Appendix A renamed. Only the server's data (FakeCatalog, SeedSales) and the tests are renamed, in a
# temporary copy, so app code that knows one of the old values fails the suite.
set -euo pipefail
cd "$(dirname "$0")/.."

ids='americano|latte|iced-tea|chicken-sandwich|veg-wrap|croissant|brownie'
ids+='|milk|shots|syrup|oat|almond|shot|vanilla|caramel|hazelnut|regular|large'
ids+='|BEVERAGE|FOOD|BAKERY|R1|R2|P1|P2|T1|C1|DEVS10'

copy=$(mktemp -d)
trap 'rm -rf "$copy"' EXIT
git ls-files -z --cached --others --exclude-standard | xargs -0 cp --parents -t "$copy"
[ ! -f local.properties ] || cp local.properties "$copy"
cd "$copy"

server=app/src/main/java/com/devsstream/cafepos/data/fake
find "$server/FakeCatalog.kt" "$server/SeedSales.kt" app/src/test -name '*.kt' -print0 |
    xargs -0 sed -i -E "s/\"( ?)($ids)( ?)\"/\"\1ZZ-\2\3\"/g"
# Expected texts in the tests also have ids inside a sentence.
find app/src/test -name '*.kt' -print0 |
    xargs -0 sed -i -E 's/(["[ ])(BEVERAGE|FOOD|BAKERY|milk|shots|syrup|T1|C1)([], ])/\1ZZ-\2\3/g; s/Size large/Size ZZ-large/g'
grep -q '"ZZ-latte"' "$server/FakeCatalog.kt"

./gradlew test "$@"
