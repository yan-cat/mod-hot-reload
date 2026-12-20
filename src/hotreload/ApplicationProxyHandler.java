package hotreload;

import arc.Application;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Wraps the SDL Application so Core.app.post() can reject callbacks created by a previous
 * game/mod generation. Old mods (network clients, background services) can still hold threads
 * that post work after a reload; without this filter those callbacks run against closed class
 * loaders or cleared old static fields and can crash the fresh game instance.
 */
public class ApplicationProxyHandler implements InvocationHandler{
    public Application delegate;
    public ClassLoader sharedLoader;
    public ClassLoader currentGameLoader;
    public ClassLoader platformLoader;

    public ApplicationProxyHandler(Application delegate, ClassLoader sharedLoader, ClassLoader currentGameLoader){
        this.delegate = delegate;
        this.sharedLoader = sharedLoader;
        this.currentGameLoader = currentGameLoader;
        ClassLoader system = ClassLoader.getSystemClassLoader();
        this.platformLoader = system == null ? null : system.getParent();
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable{
        if(method.getDeclaringClass() == Object.class){
            if("equals".equals(method.getName())) return proxy == (args == null ? null : args[0]);
            if("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
            if("toString".equals(method.getName())) return "HotReloadApplication@" + Integer.toHexString(System.identityHashCode(this));
        }

        if("post".equals(method.getName()) && args != null && args.length == 1 && args[0] instanceof Runnable){
            if(isStale((Runnable)args[0])){
                return null;
            }
        }

        try{
            return method.invoke(delegate, args);
        }catch(InvocationTargetException e){
            throw e.getCause();
        }
    }

    private boolean isStale(Runnable task){
        Class<?> type = task.getClass();
        String name = type.getName();
        //Our own overlay cleanup and reloader tasks are bound to the old mod loader on purpose.
        if(name.startsWith("hotreload.")) return false;

        ClassLoader loader = type.getClassLoader();
        if(loader == null) return false;
        if(loader == currentGameLoader) return false;

        ClassLoader parent = loader.getParent();
        while(parent != null){
            if(parent == currentGameLoader) return false;
            if(parent == sharedLoader) return true;
            if(parent == platformLoader) break;
            parent = parent.getParent();
        }

        if(loader == sharedLoader){
            //On the first reload the old game classes and arc share the same loader. Keep
            //arc/JDK callbacks, drop old mindustry.* callbacks.
            return name.startsWith("mindustry.");
        }
        if(loader == platformLoader) return false;
        return true;
    }
}
