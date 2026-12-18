#!/usr/bin/env bash
# Negative self-tests for the CI guards: each guard must pass on a known-good input and exit non-zero on a
# crafted bad one. The guards' external tools (aapt2, dexdump, gradlew) are replaced by stand-ins that print
# the fixture files in scripts/tests/fixtures, so no Android SDK or build is needed.
#
# Usage: scripts/tests/run.sh
set -uo pipefail

here=$(cd "$(dirname "$0")" && pwd)
scripts=$(dirname "$here")
fx=$here/fixtures
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
failures=0

# Fake SDK: build-tools/1/aapt2 and dexdump print $FX_* files whatever their arguments.
mkdir -p "$work/sdk/build-tools/1"
cat > "$work/sdk/build-tools/1/aapt2" <<'STUB'
#!/bin/sh
case "$2" in
  permissions) cat "$FX_PERMISSIONS" ;;
  xmltree) cat "$FX_XMLTREE" ;;
esac
STUB
cat > "$work/sdk/build-tools/1/dexdump" <<'STUB'
#!/bin/sh
cat "$FX_DEXDUMP"
STUB
chmod +x "$work/sdk/build-tools/1/aapt2" "$work/sdk/build-tools/1/dexdump"
export ANDROID_HOME=$work/sdk

# check-dex.py insists on an APK with a classes.dex; its content is irrelevant to the stub.
apk=$work/app.apk
python3 -I -c 'import sys, zipfile; zipfile.ZipFile(sys.argv[1], "w").writestr("classes.dex", "")' "$apk"

expect() { # expect pass|fail <name> <command...>
  local want=$1 name=$2
  shift 2
  "$@" > "$work/out" 2>&1
  local code=$?
  if { [ "$want" = pass ] && [ $code -eq 0 ]; } || { [ "$want" = fail ] && [ $code -ne 0 ]; }; then
    echo "ok   $name"
  else
    echo "FAIL $name (wanted $want, exit $code)"
    cat "$work/out"
    failures=$((failures + 1))
  fi
}

manifest() { # manifest <permissions file> <xmltree file>
  FX_PERMISSIONS=$1 FX_XMLTREE=$2 "$scripts/check-manifest.py" "$apk"
}
dex() { # dex --code|--classes <dexdump file>
  FX_DEXDUMP=$2 "$scripts/check-dex.py" "$1" "$apk"
}

# --- check-manifest.py ---
expect pass "manifest: good" manifest "$fx/permissions-good.txt" "$fx/xmltree-good.txt"

for extra in ACCESS_NETWORK_STATE BLUETOOTH_CONNECT SEND_SMS READ_CONTACTS; do
  cp "$fx/permissions-good.txt" "$work/p-extra.txt"
  echo "uses-permission: name='android.permission.$extra'" >> "$work/p-extra.txt"
  expect fail "manifest: $extra added" manifest "$work/p-extra.txt" "$fx/xmltree-good.txt"
done

grep -v 'android.permission.INTERNET' "$fx/permissions-good.txt" > "$work/p-no-internet.txt"
expect fail "manifest: INTERNET dropped (the mail reader needs it)" manifest "$work/p-no-internet.txt" "$fx/xmltree-good.txt"

grep -v 'POST_NOTIFICATIONS' "$fx/permissions-good.txt" > "$work/p-dropped.txt"
expect fail "manifest: permission dropped" manifest "$work/p-dropped.txt" "$fx/xmltree-good.txt"

sed 's|^    A: package=.*|&\n    A: http://schemas.android.com/apk/res/android:sharedUserId(0x0101000b)="x.y" (Raw: "x.y")|' \
  "$fx/xmltree-good.txt" > "$work/x-shared.txt"
expect fail "manifest: sharedUserId added" manifest "$fx/permissions-good.txt" "$work/x-shared.txt"

{
  cat "$fx/xmltree-good.txt"
  echo '      E: service (line=50)'
  echo '        A: http://schemas.android.com/apk/res/android:name(0x01010003)="dev.sprklmn.lekhya.Sneaky" (Raw: "dev.sprklmn.lekhya.Sneaky")'
  echo '        A: http://schemas.android.com/apk/res/android:exported(0x01010010)=true'
} > "$work/x-exported.txt"
expect fail "manifest: new exported component" manifest "$fx/permissions-good.txt" "$work/x-exported.txt"

grep -v 'BROADCAST_SMS' "$fx/xmltree-good.txt" > "$work/x-unguarded.txt"
expect fail "manifest: exported component loses its guard" manifest "$fx/permissions-good.txt" "$work/x-unguarded.txt"

sed 's/protectionLevel(0x01010009)=0x00000002/protectionLevel(0x01010009)=0x00000000/' \
  "$fx/xmltree-good.txt" > "$work/x-protection.txt"
expect fail "manifest: protection level dropped" manifest "$fx/permissions-good.txt" "$work/x-protection.txt"

# --- check-dex.py ---
expect pass "dex code: good (library code may touch java/net)" dex --code "$fx/dexdump-good.txt"
expect pass "dex classes: good" dex --classes "$fx/dexdump-good.txt"
expect fail "dex: unknown check" dex --everything "$fx/dexdump-good.txt"

for ref in 'Ljava/net/URL;.openStream:()V' \
           'Landroid/webkit/WebView;.loadUrl:(Ljava/lang/String;)V' \
           'Ldalvik/system/DexClassLoader;.<init>:()V' \
           'Landroid/net/Uri;.parse:(Ljava/lang/String;)Landroid/net/Uri;'; do
  {
    cat "$fx/dexdump-good.txt"
    echo "Class #3            -"
    echo "  Class descriptor  : 'Ldev/sprklmn/lekhya/Bad;'"
    echo "      0000: invoke-static {v0}, $ref"
  } > "$work/d-bad.txt"
  expect fail "dex code: Lekhya class references ${ref%%.*}" dex --code "$work/d-bad.txt"
done

# The mail reader may open a TLS socket and check the certificate the system's way; nothing else.
mail_class() { # mail_class <class descriptor> <reference>...
  { cat "$fx/dexdump-good.txt"
    echo "Class #3            -"
    echo "  Class descriptor  : '$1'"
    shift
    for ref in "$@"; do echo "      0000: invoke-static {v0}, $ref"; done
  } > "$work/d-mail.txt"
}
mail_class 'Ldev/sprklmn/lekhya/mail/MailServer;' \
  'Ljavax/net/ssl/SSLSocketFactory;.getDefault:()Ljavax/net/SocketFactory;' \
  'Ljava/net/Socket;.connect:(Ljava/net/SocketAddress;I)V' \
  'Ljava/net/InetSocketAddress;.<init>:(Ljava/lang/String;I)V' \
  'Ljavax/net/ssl/SSLSocket;.startHandshake:()V' \
  'Ljavax/net/ssl/SSLParameters;.setServerNames:(Ljava/util/List;)V' \
  'Ljavax/net/ssl/HttpsURLConnection;.getDefaultHostnameVerifier:()Ljavax/net/ssl/HostnameVerifier;'
expect pass "dex code: mail reader opens a verified TLS socket" dex --code "$work/d-mail.txt"

for ref in 'Ljava/net/URL;.openStream:()V' \
           'Ljava/net/HttpURLConnection;.connect:()V' \
           'Lokhttp3/OkHttpClient;.<init>:()V' \
           'Ljavax/net/ssl/HttpsURLConnection;.connect:()V' \
           'Ljava/net/DatagramSocket;.<init>:()V' \
           'Ljava/net/ServerSocket;.<init>:()V' \
           'Ljava/net/Socket;.<init>:()V' \
           'Ljavax/net/SocketFactory;.getDefault:()Ljavax/net/SocketFactory;' \
           'Ljavax/net/ssl/SSLContext;.getInstance:(Ljava/lang/String;)Ljavax/net/ssl/SSLContext;' \
           'Ljavax/net/ssl/X509TrustManager;.checkServerTrusted:()V' \
           'Landroid/net/ConnectivityManager;.getActiveNetwork:()V' \
           'Landroid/webkit/WebView;.loadUrl:(Ljava/lang/String;)V' \
           'Ldalvik/system/DexClassLoader;.<init>:()V'; do
  mail_class 'Ldev/sprklmn/lekhya/mail/Bad;' "$ref"
  expect fail "dex code: mail reader references ${ref%%.*}" dex --code "$work/d-mail.txt"
done

# Only the mail package is exempt: not a neighbour with a similar name, and not the rest of Lekhya.
mail_class 'Ldev/sprklmn/lekhya/mailer/Bad;' 'Ljavax/net/ssl/SSLSocketFactory;.getDefault:()Ljavax/net/SocketFactory;'
expect fail "dex code: a package named like mail is not the mail reader" dex --code "$work/d-mail.txt"
mail_class 'Ldev/sprklmn/lekhya/data/Bad;' 'Ljavax/net/ssl/SSLSocketFactory;.getDefault:()Ljavax/net/SocketFactory;'
expect fail "dex code: a TLS socket outside the mail reader" dex --code "$work/d-mail.txt"
mail_class 'Ldev/sprklmn/lekhya/ui/Bad;' 'Ljava/net/Socket;.connect:(Ljava/net/SocketAddress;I)V'
expect fail "dex code: a socket outside the mail reader" dex --code "$work/d-mail.txt"

{
  cat "$fx/dexdump-good.txt"
  echo "Class #3            -"
  echo "  Class descriptor  : 'Lcom/example/tracker/Beacon;'"
} > "$work/d-namespace.txt"
expect fail "dex classes: new top-level namespace" dex --classes "$work/d-namespace.txt"

# R8's stand-ins for platform classes newer than the phone pass by their shape; anything more does not.
cat "$fx/dexdump-good.txt" "$fx/dexdump-placeholder.txt" > "$work/d-placeholder.txt"
expect pass "dex classes: R8 platform placeholder" dex --classes "$work/d-placeholder.txt"

placeholder_variant() { # placeholder_variant <name> <sed script>
  { cat "$fx/dexdump-good.txt"; sed "$2" "$fx/dexdump-placeholder.txt"; } > "$work/d-variant.txt"
  expect fail "dex classes: placeholder $1" dex --classes "$work/d-variant.txt"
  # A crash exits non-zero too: the class itself must be what fails.
  if ! grep -q "unexpected code namespace" "$work/out"; then
    echo "FAIL dex classes: placeholder $1 failed for another reason"
    cat "$work/out"
    failures=$((failures + 1))
  fi
}
placeholder_variant "not synthetic" 's/0x1601 (PUBLIC INTERFACE ABSTRACT SYNTHETIC)/0x0601 (PUBLIC INTERFACE ABSTRACT)/'
placeholder_variant "outside android" 's|Landroid/window/OnBackAnimationCallback;|Lcom/example/Beacon;|'
placeholder_variant "with a field" 's|^  Instance fields   -$|&\n    #0              : (in Landroid/window/OnBackAnimationCallback;)|'
placeholder_variant "with a library interface" "s|'Landroid/window/OnBackInvokedCallback;'|'Lcom/example/Hook;'|"
placeholder_variant "with another method" 's|^  Virtual methods   -$|&\n      name          : '"'"'run'"'"'|'
placeholder_variant "calling the network" 's|^08a876: .*|08a874: 7010 0000 0000 \|0004: invoke-static {v0}, Ljava/net/URL;.openStream:()V\n&|'

# --- check-dependencies.sh ---
# The script cds to its parent directory and runs ./gradlew there, so run a copy of it in a scratch tree that
# has a stand-in gradlew (prints $FX_TREE) and a baseline of its own.
mkdir -p "$work/repo/scripts" "$work/repo/gradle"
cp "$scripts/check-dependencies.sh" "$work/repo/scripts/"
cat > "$work/repo/gradlew" <<'STUB'
#!/bin/sh
cat "$FX_TREE"
STUB
chmod +x "$work/repo/gradlew"
cat > "$work/tree.txt" <<'TREE'
releaseRuntimeClasspath - Runtime classpath of compilation 'release'.
+--- androidx.core:core-ktx:1.13.0
|    \--- androidx.core:core:1.13.0 (*)
\--- org.jetbrains.kotlin:kotlin-stdlib:1.9.0 -> 2.0.0
TREE
printf '%s\n' '# baseline' androidx.core:core-ktx:1.13.0 androidx.core:core:1.13.0 \
  org.jetbrains.kotlin:kotlin-stdlib:2.0.0 > "$work/repo/gradle/release-runtime-dependencies.txt"
deps() { FX_TREE=$1 "$work/repo/scripts/check-dependencies.sh"; }
expect pass "dependencies: matches baseline" deps "$work/tree.txt"

{ cat "$work/tree.txt"; echo '\--- com.squareup.okhttp3:okhttp:4.12.0'; } > "$work/tree-added.txt"
expect fail "dependencies: module added" deps "$work/tree-added.txt"

sed 's/ -> 2.0.0/ -> 2.0.1/' "$work/tree.txt" > "$work/tree-version.txt"
expect fail "dependencies: version changed" deps "$work/tree-version.txt"

grep -v 'core-ktx' "$work/tree.txt" > "$work/tree-removed.txt"
expect fail "dependencies: module removed" deps "$work/tree-removed.txt"

if [ $failures -ne 0 ]; then
  echo "$failures self-test(s) failed." >&2
  exit 1
fi
echo "All guard self-tests passed."
