package testmod;

import arc.Events;
import arc.util.Log;
import mindustry.game.EventType.DisposeEvent;
import mindustry.mod.Mod;
import mindustry.world.Block;

public class TestMod extends Mod{
    private static int loads;

    @Override
    public void loadContent(){
        loads++;
        new Block("hotreload-test-block");
        Log.info("[hotreload-testmod] loadContent, static loads=@", loads);
    }

    @Override
    public void init(){
        Log.info("[hotreload-testmod] init, static loads=@", loads);
        Events.on(DisposeEvent.class, event -> Log.info("[hotreload-testmod] dispose event received"));
    }
}
