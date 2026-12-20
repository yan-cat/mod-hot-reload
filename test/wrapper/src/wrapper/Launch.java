package wrapper;

import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;

/**
 * Reproduces a game distribution launched from a URLClassLoader that is not the JVM's system
 * class loader (the Steam build behaves this way).
 */
public class Launch{
    public static void main(String[] args) throws Exception{
        File game = new File(args[0]);
        URLClassLoader loader = new URLClassLoader(new URL[]{game.toURI().toURL()}, ClassLoader.getSystemClassLoader());
        Thread.currentThread().setContextClassLoader(loader);

        Class<?> main = Class.forName("mindustry.desktop.DesktopLauncher", true, loader);
        String[] rest = new String[args.length - 1];
        System.arraycopy(args, 1, rest, 0, rest.length);
        Method method = main.getMethod("main", String[].class);
        method.invoke(null, (Object)rest);
    }
}
