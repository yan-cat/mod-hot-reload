package testbutton;

import arc.Core;
import arc.scene.Element;
import arc.scene.ui.TextButton;
import arc.util.Log;
import arc.util.Time;
import mindustry.Vars;
import mindustry.mod.Mod;

public class TestButton extends Mod{
    @Override
    public void init(){
        if(System.getProperty("hotreload.test.show") != null){
            Time.run(60f, () -> Vars.ui.mods.show());
            return;
        }
        if(System.getProperty("hotreload.test.button") == null) return;

        String phase = System.getProperty("hotreload.test.button.phase", "0");
        if("2".equals(phase)){
            Log.info("[hotreload-testbutton] AUTO-TEST COMPLETE: reload via button worked.");
            Time.run(60f, () -> {
                Log.info("[hotreload-testbutton] Auto-test exiting.");
                Core.app.exit();
            });
            return;
        }

        Time.run(60f, () -> {
            Vars.ui.mods.show();
            Time.run(20f, () -> {
                String expected = Core.bundle.get("hotreload.reload", "Reload All Mods");
                for(Element element : Vars.ui.mods.buttons.getChildren()){
                    if(element instanceof TextButton){
                        CharSequence text = ((TextButton)element).getText();
                        Log.info("[hotreload-testbutton] button: @", text);
                        if(text != null && text.toString().contains(expected)){
                            int next = Integer.parseInt(System.getProperty("hotreload.test.button.phase", "0")) + 1;
                            System.setProperty("hotreload.test.button.phase", String.valueOf(next));
                            Log.info("[hotreload-testbutton] Clicking the reload button in the mods dialog...");
                            ((TextButton)element).getClickListener().clicked(null, 0f, 0f);
                            return;
                        }
                    }
                }
                Log.err("[hotreload-testbutton] Reload button not found.");
                Core.app.exit();
            });
        });
    }
}
