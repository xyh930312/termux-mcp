package com.termux.app.mcp.tools.fs;
import com.termux.app.mcp.tools.fs.FsSpecs;
import com.termux.app.mcp.core.ToolContext;
import com.termux.app.mcp.core.ToolRegistry;
import com.termux.app.mcp.core.ToolSet;
import com.termux.shared.mcp.McpToolSpec;
import java.util.Map;

/** 文件类工具集门面：读写列表、变更、查找分别委托给子类。 */
public final class FsToolSet extends ToolSet {
    public static final String GROUP = "fs";
    private final FsReadWrite readWrite;
    private final FsMutations mutations;
    private final FsFinder finder;

    public FsToolSet(ToolContext ctx) {
        super(ctx);
        readWrite = new FsReadWrite(ctx);
        mutations = new FsMutations(ctx);
        finder = new FsFinder(ctx);
    }

    public void register(ToolRegistry reg) {
        reg.register(make(FsSpecs.fs_read, readWrite::fsRead, true));
        reg.register(make(FsSpecs.fs_write, readWrite::fsWrite, true));
        reg.register(make(FsSpecs.fs_list, readWrite::fsList, true));
        reg.register(make(FsSpecs.fs_stat, readWrite::fsStat, true));
        reg.register(make(FsSpecs.fs_delete, mutations::fsDelete, true));
        reg.register(make(FsSpecs.fs_move, mutations::fsMove, true));
        reg.register(make(FsSpecs.fs_mkdir, mutations::fsMkdir, true));
        reg.register(make(FsSpecs.fs_find, finder::fsFind, true));
        reg.register(make(FsSpecs.fs_copy, mutations::fsCopy, true));
    }

    public String fsRead(Map<String, Object> args) throws McpToolSpec.McpError { return readWrite.fsRead(args); }
    public String fsWrite(Map<String, Object> args) throws McpToolSpec.McpError { return readWrite.fsWrite(args); }
    public String fsList(Map<String, Object> args) throws McpToolSpec.McpError { return readWrite.fsList(args); }
    public String fsStat(Map<String, Object> args) throws McpToolSpec.McpError { return readWrite.fsStat(args); }
    public String fsDelete(Map<String, Object> args) throws McpToolSpec.McpError { return mutations.fsDelete(args); }
    public String fsMove(Map<String, Object> args) throws McpToolSpec.McpError { return mutations.fsMove(args); }
    public String fsMkdir(Map<String, Object> args) throws McpToolSpec.McpError { return mutations.fsMkdir(args); }
    public String fsFind(Map<String, Object> args) throws McpToolSpec.McpError { return finder.fsFind(args); }
    public String fsCopy(Map<String, Object> args) throws McpToolSpec.McpError { return mutations.fsCopy(args); }
}
