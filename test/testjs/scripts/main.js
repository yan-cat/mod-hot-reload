print("[hotreload-testjs] script loaded");

let counter = 0;

Events.on(ClientLoadEvent, e => {
    counter++;
    print("[hotreload-testjs] ClientLoadEvent " + counter);
});
