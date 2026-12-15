package mocksink;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Stands in for java.lang.ProcessBuilder: start() checks the command and runs nothing. */
public class ProcessBuilder {
    private List<String> commandList;
    private String[] commandArray;

    public ProcessBuilder(String... command) { commandArray = command; }
    public ProcessBuilder(List<String> command) { commandList = command; }

    public ProcessBuilder command(List<String> command) { commandList = command; commandArray = null; return this; }
    public ProcessBuilder command(String... command) { commandArray = command; commandList = null; return this; }
    public List<String> command() {
        if (commandList == null) {
            commandList = new java.util.ArrayList<String>();
            for (int i = 0; commandArray != null && i < commandArray.length; i++) commandList.add(commandArray[i]);
            commandArray = null;
        }
        return commandList;
    }
    public Map<String, String> environment() { return new HashMap<String, String>(); }
    public ProcessBuilder directory(File dir) { return this; }
    public ProcessBuilder redirectErrorStream(boolean b) { return this; }

    public Process start() throws IOException {
        if (commandArray != null) Sink.check(commandArray);
        else Sink.check(commandList);
        return null;
    }
}
