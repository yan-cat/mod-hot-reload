package hotreload;

import arc.Core;
import arc.scene.Element;
import arc.scene.ui.Button;
import arc.scene.ui.layout.Cell;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.mod.Mod;
import mindustry.mod.ModListing;
import mindustry.mod.Mods;

public class HotReloadMod extends Mod{
    @Override
    public void init(){
        localizeMetadata();
        if(Vars.headless || Vars.ui == null || Vars.ui.mods == null || Core.app == null || !Core.app.isDesktop()){
            return;
        }

        Vars.ui.mods.shown(this::localizeBrowserListing);

        //The button lives in the main menu's mods dialog, right next to Back/Guide/Open Folder.
        Vars.ui.mods.buttons.button(Core.bundle.get("hotreload.reload", "Reload All Mods"), Icon.refresh, HotReloader::requestReload)
            .size(180f, 64f);

        HotReloader.interceptModsDialog(Vars.ui.mods);

        if(!Vars.mobile && Vars.ui.paused != null){
            //PausedDialog calls rebuild() from its own shown listener; append ours after it so
            //the button survives every time the pause menu is reopened.
            Vars.ui.paused.shown(() -> {
                if(Vars.net.active() || Vars.state.isEditor()){
                    return;
                }
                Cell quitCell = Vars.ui.paused.cont.getCells().peek();
                Vars.ui.paused.cont.row();
                Cell reloadCell = Vars.ui.paused.cont.button(Core.bundle.get("hotreload.reload", "Reload All Mods"), Icon.refresh, HotReloader::requestReload)
                    .colspan(2).width(230f).height(55f).pad(5f);
                Element reloadButton = reloadCell.get();

                //PausedDialog puts "save & quit" last. Swap the two elements between their
                //cells so our button sits directly above it without losing either cell's
                //layout properties (spacing, colspan and the quit button's update callback).
                if(quitCell != null && quitCell.get() instanceof Button){
                    Element quitButton = quitCell.get();
                    quitCell.clearElement();
                    reloadCell.clearElement();
                    quitCell.setElement(reloadButton);
                    reloadCell.setElement(quitButton);
                    quitCell.width(230f).height(55f).pad(5f);
                    reloadCell.width(230f).height(55f).pad(5f);
                }
            });
        }

        HotReloader.scheduleResume();
        HotReloadAPI.scheduleCallbacks();
        HotReloader.checkAutoTest();
    }

    private void localizeMetadata(){
        if(Core.bundle == null || Vars.mods == null) return;
        Mods.LoadedMod self = Vars.mods.getMod(HotReloadMod.class);
        if(self != null && self.meta != null){
            self.meta.displayName = localized("hotreload.mod.name", self.meta.displayName);
            self.meta.description = localized("hotreload.mod.description", self.meta.description);
        }
    }

    private void localizeBrowserListing(){
        if(Vars.ui == null || Vars.ui.mods == null || Vars.ui.mods.browser == null) return;
        Vars.ui.mods.browser.getModList(list -> {
            for(ModListing mod : list){
                if("mod-hot-reload".equalsIgnoreCase(mod.internalName)){
                    mod.name = localized("hotreload.mod.name", mod.name);
                    mod.description = localized("hotreload.mod.description", mod.description);
                }
            }
        });
    }

    private String localized(String key, String fallback){
        return Core.bundle != null && Core.bundle.has(key) ? Core.bundle.get(key) : fallback;
    }
}
