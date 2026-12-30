"""Compare the patched biome resolver coordinates with the original eight-corner search."""
from pathlib import Path
import re
import subprocess
import tempfile


def apply_patch(base, patch):
    # Exercise the tracked patch even when Gradle's generated source tree is stale.
    source = base.splitlines()
    output = []
    cursor = 0
    parts = re.split(r"^@@ -(\d+),(\d+) \+_,(\d+) @@\n", patch, flags=re.M)
    for i in range(1, len(parts), 4):
        start, old, new = map(int, parts[i:i+3])
        start -= 1
        hunk = parts[i+3].splitlines()
        before = [line[1:] for line in hunk if line[0] != "+"]
        after = [line[1:] for line in hunk if line[0] != "-"]
        if len(before) != old or len(after) != new or source[start:start+old] != before:
            raise ValueError(f"Unexpected biome patch hunk at line {start+1}")
        output.extend(source[cursor:start])
        output.extend(after)
        cursor = start + old
    return "\n".join(output + source[cursor:])


mc = Path("projects/base/src/main/java/net/minecraft")
path = Path("world/level/biome/BiomeManager.java")
base = (mc/path).read_text(encoding="utf8")
patched = apply_patch(base, Path(f"patches/net/minecraft/{path}.patch").read_text(encoding="utf8"))


def lookup(source, name):
    start = source.index("public Holder<Biome> getBiome(int x")
    end = source.index("\n    }", start)
    return source[start:end+6].replace("Holder<Biome> getBiome", "Point " + name)


code = """
import net.minecraft.util.LinearCongruentialGenerator;
import java.util.Random;
class BiomeCheck {
    private long biomeZoomSeed;
    record Point(int x, int y, int z) {}
    static class Mth {
        static double square(double n) {return n*n;}
    }
    int queries;
    BiomeCheck noiseBiomeSource = this;
    Point getNoiseBiome(int x, int y, int z) {
        queries++;
        return new Point(x,y,z);
    }
""" + lookup(base, "reference") + lookup(patched, "candidate") + """
    public static void main(String[] args) {
        if (BLAST_FOCUS != Boolean.parseBoolean(args[0])) throw new AssertionError("option");
        if (BLAST_BOUNDS.length != (BLAST_FOCUS ? 512 : 0)) throw new AssertionError("table length");
        for (int index=0; index<BLAST_BOUNDS.length; index++) {
            int x=index>>7, y=(index>>5)&3, z=(index>>3)&3, corner=index&7;
            double expected=BLAST_CLOSEST[(corner&4)==0 ? x : 4-x]
                          + BLAST_CLOSEST[(corner&2)==0 ? y : 4-y]
                          + BLAST_CLOSEST[(corner&1)==0 ? z : 4-z];
            if (BLAST_BOUNDS[index]!=expected) throw new AssertionError("table index "+index);
        }
        var random = new Random(20261230L);
        var test = new BiomeCheck();
        int checked = 0;
        for (int n=0; n<4096; n++) {
            test.biomeZoomSeed = switch(n) {
                case 0 -> Long.MIN_VALUE;
                case 1 -> Long.MAX_VALUE;
                case 2 -> 0;
                default -> random.nextLong();
            };
            int x=n==0 ? Integer.MIN_VALUE : random.nextInt() & ~3;
            int y=n==1 ? Integer.MAX_VALUE-3 : random.nextInt(1024)-512;
            int z=n==2 ? -4 : random.nextInt() & ~3;
            for (int i=0; i<64; i++) {
                int a=x+(i>>4), b=y+((i>>2)&3), c=z+(i&3);
                test.queries=0;
                Point expected=test.reference(a,b,c);
                if (!expected.equals(test.candidate(a,b,c)) || test.queries!=2)
                    throw new AssertionError("seed="+test.biomeZoomSeed+" pos="+a+","+b+","+c);
                checked++;
            }
        }
        System.out.println("focusTicks="+BLAST_FOCUS+" biome positions="+checked);
    }
""" + patched[patched.index("private static final double[] BLAST_CLOSEST"):]

with tempfile.TemporaryDirectory() as out:
    java = Path(out)/"BiomeCheck.java"
    java.write_text(code, encoding="utf8")
    subprocess.run(["javac", "-d", out, str(mc/"util/LinearCongruentialGenerator.java"), str(java)], check=True)
    for enabled in ("false", "true"):
        subprocess.run(["java", "-cp", out, "-Dblast.region.focusTicks="+enabled, "BiomeCheck", enabled], check=True)
