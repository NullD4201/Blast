"""Compile the generated nearest-player method against deterministic player stand-ins."""
from pathlib import Path
import subprocess
import tempfile

source = Path("projects/youer/src/main/java/net/minecraft/world/level/EntityGetter.java").read_text(encoding="utf8")
start = source.index("default @Nullable Player getNearestPlayer(double x, double y, double z, double range,")
method = source[start:source.index("\n    }", start)+6]
method = method.replace("default ", "").replace("@Nullable ", "").replace("net.minecraft.server.level.", "")
assert "DespawnSearch.outside" in method
code = """
import java.util.*;
import java.util.function.Predicate;
class SearchCheck {
    static class Entity {
        double x,y,z;
        boolean spectator,alive,affects;
        double getX(){return x;}
        double getZ(){return z;}
        double distanceToSqr(double a,double b,double c){
            return (x-a)*(x-a)+(y-b)*(y-b)+(z-c)*(z-c);
        }
    }
    static class Player extends Entity {}
    static class ServerPlayer extends Player {}
    static class Custom extends ServerPlayer {
        double distanceToSqr(double a,double b,double c){return 0;}
    }
    static int calls;
    static class EntitySelector {
        static final Predicate<Entity> PLAYER_AFFECTS_SPAWNING = e -> {
            calls++; return !e.spectator && e.alive && e.affects;
        };
    }
    List<Player> players = new ArrayList<>();
    List<Player> getLocalPlayers(){return players;}
    """ + method + """
    public static void main(String[] args){
        var test=new SearchCheck();
        var rng=new Random(20261230);
        int checks=0, skipped=0;
        for(int trial=0;trial<5000;trial++){
            test.players.clear();
            for(int i=0;i<trial%65;i++){
                Player p=i%13==12 ? new Custom() : new ServerPlayer();
                p.x=rng.nextInt(9)-4;
                p.z=rng.nextInt(9)-4;
                p.y=rng.nextInt(5)-2;
                p.alive=rng.nextBoolean();
                p.affects=rng.nextBoolean();
                p.spectator=rng.nextBoolean();
                test.players.add(p);
            }
            for(double range:new double[]{-1,0,2,10}) for(int mode=0;mode<3;mode++){
                Predicate<Entity> filter=switch(mode){
                    case 0 -> EntitySelector.PLAYER_AFFECTS_SPAWNING;
                    case 1 -> e -> {calls++; return e.alive;};
                    default -> null;
                };
                Player expected=null;
                double best=-1;
                for(Player p:test.players) if(filter==null || filter.test(p)){
                    double d=p.distanceToSqr(0,0,0);
                    if((range<0 || d<range*range) && (best<0 || d<best)){best=d;expected=p;}
                }
                calls=0;
                if(expected!=test.getNearestPlayer(0,0,0,range,filter)) throw new AssertionError(trial);
                if(filter!=null){
                    int saved=test.players.size()-calls;
                    if((mode!=0 || range>=0 || !blast.region.DespawnSearch.ENABLED) && saved!=0)
                        throw new AssertionError("unexpected shortcut");
                    skipped+=saved;
                }
                checks++;
            }
        }
        if((skipped>0)!=blast.region.DespawnSearch.ENABLED) throw new AssertionError("mode");
        System.out.println("checks="+checks+" skipped="+skipped);
    }
}
"""
with tempfile.TemporaryDirectory() as out:
    path = Path(out)/"SearchCheck.java"
    path.write_text(code, encoding="utf8")
    subprocess.run(["javac", "-d", out, "src/main/java/blast/region/DespawnSearch.java", str(path)], check=True)
    for enabled in ("false", "true"):
        subprocess.run(["java", "-cp", out, "-Dblast.region.pruneDespawn="+enabled, "SearchCheck"], check=True)
