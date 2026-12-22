"""Tests for the scripts that put an APK's prefix together. Needs gcc, dpkg-deb and a shell:

    python3 -m unittest discover tests
"""
import contextlib
import importlib.util
import io
import os
import subprocess
import sys
import tempfile
import unittest
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PREFIX = "/data/data/com.tenrex/files/usr"
STAGE = "etc/termux/termux-bootstrap/second-stage/termux-bootstrap-second-stage.sh"


def load(rel):
    spec = importlib.util.spec_from_file_location(os.path.basename(rel)[:-3].replace("-", "_"), os.path.join(ROOT, rel))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


sys.path.insert(0, os.path.join(ROOT, "ci"))
import elf  # noqa: E402

bundle, check, fix = load("ci/bundle-openssl.py"), load("ci/check-apk.py"), load("fix-bootstrap.py")


def quietly(fn, *args):
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        fn(*args)
    return out.getvalue()


class Case(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = tmp.name

    def path(self, name):
        return os.path.join(self.dir, name)

    def read(self, name):
        with open(self.path(name), "rb") as f:
            return f.read()

    def build(self, name, *needs, runpath=PREFIX + "/lib", program=False):
        """A library, or a program that prints what the libraries it needs say."""
        src = self.path(name + ".c")
        fn = name.split(".")[0].replace("-", "_")
        with open(src, "w") as f:
            for n in needs:
                f.write("int %s(void);\n" % n.split(".")[0])
            calls = " + ".join(["%s()" % n.split(".")[0] for n in needs] or ["1"])
            f.write("#include <stdio.h>\nint %s(void) { %s return %s; }\n"
                    % ("main" if program else fn, 'printf("%%d\\n", %s);' % calls if program else "", "0" if program else calls))
        # -l:NAME would need the prefix's own names; libc is libc.so on Android, libc.so.6 here.
        cmd = ["gcc", "-o", self.path(name), src, "-Wl,-rpath," + runpath, "-Wl,--enable-new-dtags", "-L" + self.dir,
               "-Wl,-rpath-link," + self.dir]
        cmd += ["-l:" + n for n in needs]
        if not program:
            cmd += ["-shared", "-fPIC", "-Wl,-soname," + name]
        subprocess.run(cmd, check=True)
        return self.read(name)

    def bootstrap(self, files, status, manager="apt", arch="aarch64", links=()):
        with zipfile.ZipFile(self.path("bootstrap.zip"), "w") as z:
            for name, data in files.items():
                z.writestr(name, data)
            z.writestr("SYMLINKS.txt", "".join("%s\u2190./%s\n" % l for l in links))
            z.writestr("var/lib/dpkg/status", "".join(
                "Package: %s\nStatus: install ok installed\n%sDescription: x\n\n" % (n, "Depends: %s\n" % d if d else "")
                for n, d in status.items()))
            z.writestr(STAGE, 'export TERMUX_PACKAGE_MANAGER="%s"\nexport TERMUX_PACKAGE_ARCH="%s"\n' % (manager, arch))
        return self.path("bootstrap.zip")

    def apk(self, files, left_out=()):
        with zipfile.ZipFile(self.path("app.apk"), "w") as z:
            for name, data in files.items():
                if name not in left_out:
                    z.writestr("assets/cdxlab/prefix/" + name, data)
            z.writestr("assets/cdxlab/overlay.txt", "".join("644 %d %s\n" % (len(d), n) for n, d in files.items()))
        return self.path("app.apk")

    def problems(self, apk):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            try:
                check.main(apk, self.path("bootstrap.zip"))
            except SystemExit:
                pass
        return [l[len("::error::"):] for l in out.getvalue().splitlines() if l.startswith("::error::")]


class OpenSsl(Case):
    def test_codex_uses_its_own_copy(self):
        self.build("libcrypto.so.3")
        self.build("libssl.so.3", "libcrypto.so.3")
        self.build("codex", "libssl.so.3", program=True)
        elf.ANDROID.add("libc.so.6")
        self.addCleanup(elf.ANDROID.discard, "libc.so.6")
        self.bootstrap({"lib/" + n: self.read(n) for n in bundle.LIBS}, {})
        os.makedirs(self.path("usr/bin"))
        os.rename(self.path("codex"), self.path("usr/bin/codex"))
        quietly(bundle.main, self.path("bootstrap.zip"), self.path("usr/lib/ssl3"), [self.path("usr/bin/codex")])
        # The prefix has no OpenSSL at all, and it runs, from anywhere and through a link.
        os.chmod(self.path("usr/bin/codex"), 0o755)
        os.symlink(self.path("usr/bin/codex"), self.path("apply_patch"))
        for path in ("usr/bin/codex", "apply_patch"):
            run = subprocess.run([self.path(path)], cwd="/", capture_output=True, text=True)
            self.assertEqual((run.stdout, run.stderr), ("1\n", ""))

    def test_too_long_a_path_is_refused(self):
        data = self.build("libcrypto.so.3", runpath="/x")
        with self.assertRaises(ValueError):
            elf.set_runpath(data, "$ORIGIN")


class CheckApk(Case):
    def setUp(self):
        super().setUp()
        elf.ANDROID.add("libc.so.6")
        self.addCleanup(elf.ANDROID.discard, "libc.so.6")

    def test_good(self):
        crypto = self.build("libcrypto.so.3")
        codex = self.build("codex", "libcrypto.so.3", program=True)
        self.bootstrap({"lib/libcrypto.so.3": crypto}, {"openssl": "", "apt": "openssl (>= 1:3) | libressl"})
        self.assertEqual(self.problems(self.apk({"bin/codex": codex})), [])

    def test_sshd_for_a_newer_openssl(self):
        """What the 0.7.3 to 0.7.5 APKs shipped."""
        crypto = self.build("libcrypto.so.3")
        self.build("libcrypto.so.4")
        codex = self.build("codex", "libcrypto.so.3", program=True)
        os.makedirs(self.path("deb/DEBIAN"))
        os.makedirs(self.path("deb" + PREFIX + "/bin"))
        self.build("sshd", "libcrypto.so.4", program=True)
        os.rename(self.path("sshd"), self.path("deb" + PREFIX + "/bin/sshd"))
        with open(self.path("deb/DEBIAN/control"), "w") as f:
            f.write("Package: openssh\nVersion: 1\nArchitecture: all\nMaintainer: x\nDepends: openssl, ldns\nDescription: x\n")
        subprocess.run(["dpkg-deb", "-Zxz", "--build", self.path("deb"), self.path("openssh.deb")], check=True, capture_output=True)
        self.bootstrap({"lib/libcrypto.so.3": crypto}, {"openssl": ""})
        found = self.problems(self.apk({"bin/codex": codex, "var/cache/cdxlab/debs/openssh.deb": self.read("openssh.deb")}))
        self.assertEqual(found, ["bin/sshd needs libcrypto.so.4, which is not in lib",
                                 "package openssh depends on ldns, which is not there"])

    def test_a_listed_file_that_was_not_packed(self):
        """Python's cache folder, in the GitHub builds up to 0.7.5: the app stopped there."""
        codex, cache = self.build("codex", program=True), "libexec/cdxlab/__pycache__/retarget.cpython-312.pyc"
        self.bootstrap({}, {})
        found = self.problems(self.apk({"bin/codex": codex, cache: b"x"}, left_out=[cache]))
        self.assertEqual(found, [cache + " is to be installed, but is not in the APK as listed"])

    def test_the_first_bootstraps_faults(self):
        codex = self.build("codex", program=True)
        self.bootstrap({}, {"dpkg-perl": "perl, clang", "perl": ""}, manager="", arch="")
        found = self.problems(self.apk({"bin/codex": codex}))
        self.assertEqual(len(found), 3, found)

        path = self.path("bootstrap.zip")
        with zipfile.ZipFile(path, "a") as z:
            z.writestr("bin/dpkg-x", "x")
            z.writestr("var/lib/dpkg/info/dpkg-perl.list", PREFIX + "/bin/dpkg-x\n")
        quietly(fix.main, path, PREFIX, "aarch64", ["dpkg-perl"])
        self.assertEqual(self.problems(self.path("app.apk")), [])
        self.assertNotIn("bin/dpkg-x", zipfile.ZipFile(path).namelist())

    def test_fixing_a_good_bootstrap_changes_nothing(self):
        path = self.bootstrap({"bin/x": "x"}, {"apt": ""})
        before = self.read("bootstrap.zip")
        self.assertIn("nothing to fix", quietly(fix.main, path, PREFIX, "aarch64", ["dpkg-perl"]))
        self.assertEqual(self.read("bootstrap.zip"), before)


class FixPrefix(Case):
    """The script that repairs a prefix an older APK made."""

    def run_it(self):
        subprocess.run(["sh", os.path.join(ROOT, "frontend/prefix/libexec/cdxlab/fix-prefix.sh")],
                       env=dict(os.environ, PREFIX=self.dir), check=True, capture_output=True)

    def test_removes_only_its_two_packages(self):
        info = self.path("var/lib/dpkg/info")
        os.makedirs(info)
        for d in ("bin", "share/perl5/Dpkg"):
            os.makedirs(self.path(d))
        for f in ("bin/dpkg-scan", "bin/dpkg", "share/perl5/Dpkg/A.pm"):
            open(self.path(f), "w").close()
        for name, files in (("dpkg-perl", ["bin", "bin/dpkg-scan", "share", "share/perl5", "share/perl5/Dpkg", "share/perl5/Dpkg/A.pm"]),
                            ("dpkg", ["bin", "bin/dpkg"])):
            with open(os.path.join(info, name + ".list"), "w") as f:
                f.write("".join(self.path(p) + "\n" for p in files))
        keep = "Package: dpkg\nStatus: install ok installed\n\n"
        with open(self.path("var/lib/dpkg/status"), "w") as f:
            f.write("Package: dpkg-perl\nDepends: clang\n\n" + keep)
        for _ in range(2):  # and running it again does nothing
            self.run_it()
            self.assertEqual(self.read("var/lib/dpkg/status").decode(), keep)
            self.assertTrue(os.path.exists(self.path("bin/dpkg")))
            self.assertFalse(os.path.exists(self.path("bin/dpkg-scan")))
            self.assertFalse(os.path.exists(self.path("share")))
            self.assertFalse(os.path.exists(os.path.join(info, "dpkg-perl.list")))


if __name__ == "__main__":
    unittest.main()
