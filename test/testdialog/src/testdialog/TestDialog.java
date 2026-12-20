package testdialog;

import arc.Core;
import arc.util.Log;
import arc.util.Time;
import mindustry.Vars;
import mindustry.mod.Mod;
import mindustry.mod.Mods;

public class TestDialog extends Mod{
    @Override
    public void init(){
        if(System.getProperty("hotreload.test.dialog") == null) return;

        if("1".equals(System.getProperty("hotreload.test.dialog.phase"))){
            Log.info("[hotreload-testdialog] AUTO-TEST COMPLETE: closing the mods dialog after a toggle reloaded in-process.");
            Time.run(60f, () -> {
                Log.info("[hotreload-testdialog] Auto-test exiting.");
                Core.app.exit();
            });
            return;
        }

        Time.run(60f, () -> {
            Vars.ui.mods.show();
            Time.run(20f, () -> {
                int contentChildren = Vars.ui.mods.cont.getChildren().size;
                Log.info("[hotreload-testdialog] Mods dialog content children: @", contentChildren);
                if(contentChildren == 0){
                    Log.err("[hotreload-testdialog] Mods dialog content is blank; shown callback was lost.");
                    Core.app.exit();
                    return;
                }
                Mods.LoadedMod mod = Vars.mods.getMod("hotreload-testmod");
                if(mod == null){
                    Log.err("[hotreload-testdialog] Test mod is missing.");
                    Core.app.exit();
                    return;
                }
                Vars.mods.setEnabled(mod, false);
                System.setProperty("hotreload.test.dialog.phase", "1");
                Log.info("[hotreload-testdialog] Toggling a mod off and closing the mods dialog...");
                Vars.ui.mods.hide();
            });
        });
    }
}
