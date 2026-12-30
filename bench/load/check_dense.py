"""Run the patched inner loops against deterministic stand-ins after Gradle setup."""
from pathlib import Path
import subprocess
import tempfile

mc = Path("projects/youer/src/main/java/net/minecraft")
server = (mc / "server/level/ServerLevel.java").read_text(encoding="utf8")
spawn = (mc / "world/level/NaturalSpawner.java").read_text(encoding="utf8")
ticks = server[server.index("int tickingBlocks = -1;"):]
ticks = ticks[:ticks.index("final BlockState state = states.get(location);")]
nearest = spawn[spawn.index("Player nearest = null;", spawn.index("double nearestPlayerDistance(")):]
nearest = nearest[:nearest.index("Player fallback =")].replace("net.minecraft.server.level.ServerPlayer", "Player")
nearest = nearest.replace("ca.spottedleaf.moonrise.common.misc.NearbyPlayers.GENERAL_AREA_VIEW_DISTANCE_BLOCKS", "128")

code = """
import java.util.Random;
import java.util.function.Predicate;

class DenseCheck {
    static boolean BLAST_DENSE_TICKS;
    static class ListStub {
        int size, reads;
        int size() { reads++; return size; }
        int getRaw(int i) {
            if (i >= size) throw new AssertionError("stale index");
            return i;
        }
    }
    static String ticks(int seed, int tickSpeed, int size) {
        var simpleRandom = new Random(seed);
        var tickList = new ListStub();
        tickList.size = size;
        var hits = new StringBuilder();
        """ + ticks + """
            hits.append(location).append(',');
            // Simulate block/fluid callbacks consuming randomness and changing the list.
            tickList.size = simpleRandom.nextInt(4097);
        }
        if (size == 0 && tickList.reads != (BLAST_DENSE_TICKS ? Math.min(1,tickSpeed) : tickSpeed))
            throw new AssertionError("misses");
        return hits.append(':').append(simpleRandom.nextInt()).toString();
    }
    static class Player {
        double distance;
        boolean eligible;
        int reads;
        double distanceToSqr(double x,double y,double z) { reads++; return distance; }
    }
    static class Custom extends Player {}
    static double search(Player[] players) {
        double x=0,y=0,z=0;
        Predicate<Player> filter = p -> p.eligible;
        var nearby = new ListStub();
        nearby.size = players.length;
        if (true) {
            """ + nearest + """
        return -1; // The fallback lookup itself is covered by server tests.
    }
    public static void main(String[] args) {
        int tests=0;
        for (int seed=0;seed<512;seed++) for (int speed : new int[]{0,1,3,16,128})
            for (int size : new int[]{0,1,16,2048,4096}) {
                BLAST_DENSE_TICKS=false;
                String old=ticks(seed,speed,size);
                BLAST_DENSE_TICKS=true;
                if (!old.equals(ticks(seed,speed,size))) throw new AssertionError("random order");
                tests++;
            }
        System.out.println("tick cases " + tests);
        tests=0;
        for (int mask=0;mask<256;mask++) for (int kind=0;kind<2;kind++)
            for (double d : new double[]{0,576,577,12543,12544,12545}) {
                Player[] ps=new Player[8];
                for (int i=0;i<8;i++) {
                    ps[i]=kind==0 ? new Player() : new Custom();
                    ps[i].eligible=(mask & (1<<i))!=0;
                    ps[i].distance=d+(i%3);
                }
                BLAST_DENSE_TICKS=false;
                double result=search(ps);
                for (Player p:ps) p.reads=0;
                BLAST_DENSE_TICKS=true;
                if (result!=search(ps)) throw new AssertionError("distance");
                int reads=0;
                for (Player p:ps) reads+=p.reads;
                if (reads!=(kind==1 && result>=0 ? 9 : 8)) throw new AssertionError("custom");
                tests++;
            }
        System.out.println("distance cases " + tests);
    }
}
"""
with tempfile.TemporaryDirectory() as folder:
    path = Path(folder) / "DenseCheck.java"
    path.write_text(code, encoding="utf8")
    subprocess.run(["java", str(path)], check=True)
