package app.spaceeq.shell;

interface IShellService {
    void destroy() = 16777114;
    int uid() = 1;
    /** Runs a command through sh -c. The returned pipe carries merged output, ending with a line "__EXIT__:code". */
    ParcelFileDescriptor exec(String command, int timeoutMs) = 2;
}
