package counterblast;

import net.neoforged.fml.common.Mod;
import org.slf4j.LoggerFactory;

@Mod("counterblast")
public final class CounterBlast {

    public CounterBlast() {
        LoggerFactory.getLogger("CounterBlast").info("Feathers are counted by {}", OnlyOnBlast.ACTIVE ? "region" : "the original mod");
    }
}
