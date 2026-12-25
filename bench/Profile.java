import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import jdk.jfr.consumer.*;

/** Prints where the server thread's samples fall inside Dynamic Atmosphere's tick. */
public class Profile {
    static final String OWN = "io.github.brooswitminecraft.dynamicatmosphere.";

    static String name(RecordedFrame f) {
        String type = f.getMethod().getType().getName();
        return type.substring(type.lastIndexOf('.') + 1) + "." + f.getMethod().getName();
    }

    public static void main(String[] args) throws Exception {
        var inclusive = new HashMap<String, Integer>();
        var leaf = new HashMap<String, Integer>();
        var scan = new HashMap<String, Integer>();
        int server = 0, own = 0;
        try (var file = new RecordingFile(Path.of(args[0]))) {
            while (file.hasMoreEvents()) {
                var e = file.readEvent();
                if (!e.getEventType().getName().equals("jdk.ExecutionSample") || e.getStackTrace() == null) continue;
                var thread = e.getThread("sampledThread");
                if (thread == null || !"Server thread".equals(thread.getJavaName())) continue;
                server++;
                var frames = e.getStackTrace().getFrames();
                var mine = new LinkedHashSet<String>();
                for (var f : frames) if (f.getMethod().getType().getName().startsWith(OWN)) mine.add(name(f));
                if (mine.isEmpty()) continue;
                own++;
                for (String n : mine) inclusive.merge(n, 1, Integer::sum);
                leaf.merge(name(frames.getFirst()), 1, Integer::sum);
                if (mine.contains("RecurringSourcePass.visit"))
                    scan.merge(frames.stream().limit(6).map(Profile::name).collect(Collectors.joining(" < ")), 1, Integer::sum);
            }
        }
        System.out.println(args[0] + ": " + server + " server-thread samples over the whole boot, " + own + " with Dynamic Atmosphere on the stack");
        print("Dynamic Atmosphere methods, inclusive", inclusive, 60);
        print("top frames", leaf, 25);
        print("recurring scan stacks", scan, 30);
    }

    static void print(String title, Map<String, Integer> counts, int limit) {
        System.out.println("\n" + title);
        counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(limit)
            .forEach(e -> System.out.printf("%6d %s%n", e.getValue(), e.getKey()));
    }
}
