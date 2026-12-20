package testinput;

import arc.Core;
import arc.input.InputProcessor;
import arc.util.Log;
import arc.util.Time;
import mindustry.Vars;
import mindustry.mod.Mod;

public class TestInput extends Mod{
    @Override
    public void init(){
        Time.run(30f, () -> {
            Log.info("[hotreload-testinput] processors: @", Core.input.getInputProcessors().size);
            for(InputProcessor processor : Core.input.getInputProcessors()){
                Log.info("[hotreload-testinput]   @", processor.getClass().getName());
            }
            Log.info("[hotreload-testinput] control.input present: @", Vars.control != null && Core.input.getInputProcessors().contains(Vars.control.input));
            Log.info("[hotreload-testinput] scene present: @", Core.scene != null && Core.input.getInputProcessors().contains(Core.scene));
            Log.info("[hotreload-testinput] keyboard device present: @", Core.input.getInputProcessors().contains(Core.input.getKeyboard()));
        });
    }
}
