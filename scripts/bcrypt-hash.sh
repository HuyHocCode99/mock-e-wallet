#!/usr/bin/env bash
# Prints a BCrypt hash for ADMIN_BOOTSTRAP_PASSWORD_HASH. The password is read without echo
# (not in shell history, not in `ps`). Uses spring-security-crypto from the local Maven repo,
# so run `mvn -q -DskipTests package` once first.
set -euo pipefail
COST="${1:-10}"
CRYPTO="$(find ~/.m2/repository/org/springframework/security/spring-security-crypto -name 'spring-security-crypto-*.jar' | sort | tail -1)"
JCL="$(find ~/.m2/repository/org/springframework/spring-jcl -name 'spring-jcl-*.jar' | sort | tail -1)"
[[ -n "$CRYPTO" && -n "$JCL" ]] || { echo "spring-security-crypto not found in ~/.m2: run mvn package first"; exit 1; }
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
cat > "$TMP/Hash.java" <<'JAVA'
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
public class Hash {
    public static void main(String[] a) {
        java.io.Console c = System.console();
        if (c == null) { System.err.println("Run in an interactive terminal"); System.exit(1); }
        char[] p1 = c.readPassword("Admin password: ");
        char[] p2 = c.readPassword("Repeat: ");
        if (!java.util.Arrays.equals(p1, p2)) { System.err.println("Passwords differ"); System.exit(1); }
        if (p1.length < 12) { System.err.println("Use at least 12 characters for an admin"); System.exit(1); }
        System.out.println(new BCryptPasswordEncoder(Integer.parseInt(a[0])).encode(new String(p1)));
        java.util.Arrays.fill(p1, ' '); java.util.Arrays.fill(p2, ' ');
    }
}
JAVA
java -cp "$CRYPTO:$JCL" "$TMP/Hash.java" "$COST"
