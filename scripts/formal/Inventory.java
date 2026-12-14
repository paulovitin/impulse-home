import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import javax.lang.model.element.*;
import javax.tools.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

/** Resolve fields with javac so local variables and identically named fields stay separate. */
public final class Inventory extends TreePathScanner<Void, Void> {
    private static final Set<String> MUTATORS = Set.of("add", "addAll", "addLast", "addFirst",
            "put", "putAll", "remove", "removeFirst", "removeLast", "clear", "offer", "poll", "push",
            "pop", "replace", "set", "append", "incrementAndGet", "getAndSet", "compareAndSet");
    private static final Set<String> ASYNC = Set.of("post", "postDelayed", "postAtTime", "postOnAnimation",
            "postFrameCallback", "removeFrameCallback", "removeCallbacks", "removeCallbacksAndMessages",
            "runOnUiThread", "execute", "submit", "schedule", "scheduleAtFixedRate", "sendMessageDelayed");
    private static final class Field {
        final String key, type, source;
        final Set<String> writers = new TreeSet<>(), guards = new TreeSet<>(), readers = new TreeSet<>();
        Field(String key, String type, String source) {
            this.key = key;
            this.type = type;
            this.source = source;
        }
    }

    private final Trees trees;
    private final Map<Element,Field> fields = new LinkedHashMap<>();
    private final PrintWriter edges;
    private int writes, callbacks, conditions;
    private boolean declarations = true;

    private Inventory(JavacTask compiler, PrintWriter edges) {
        trees = Trees.instance(compiler);
        this.edges = edges;
    }

    private String site(Tree tree) {
        CompilationUnitTree unit = getCurrentPath().getCompilationUnit();
        long offset = trees.getSourcePositions().getStartPosition(unit, tree);
        return Path.of(unit.getSourceFile().toUri()).getFileName() + ":"
                + (offset < 0 ? "?" : unit.getLineMap().getLineNumber(offset));
    }

    private String method() {
        String callback = "";
        for (Tree node : getCurrentPath()) {
            if (node instanceof LambdaExpressionTree) callback = "/lambda@" + site(node);
            if (node instanceof MethodTree m) return m.getName() + "@" + site(m) + callback;
        }
        return "<initializer>@" + site(getCurrentPath().getLeaf()) + callback;
    }

    @Override public Void visitVariable(VariableTree node, Void p) {
        if (declarations) {
            Element element = trees.getElement(getCurrentPath());
            if (element instanceof VariableElement v && v.getKind() == ElementKind.FIELD
                    && v.getConstantValue() == null) {
                String key = v.getEnclosingElement() + "." + v.getSimpleName();
                fields.put(v, new Field(key, v.asType().toString(), site(node)));
            }
        }
        return super.visitVariable(node, p);
    }

    private static String text(Tree t) {
        String s = t.toString().replaceAll("\\s+", " ");
        return s.length() > 160 ? s.substring(0, 157) + "..." : s;
    }

    private String guard() {
        Tree child = null;
        for (Tree node : getCurrentPath()) {
            if (node instanceof IfTree i) return (i.getElseStatement() == child ? "else " : "") + text(i.getCondition());
            if (node instanceof CaseTree c) return "case " + c.getExpressions();
            if (node instanceof ConditionalExpressionTree t) return text(t.getCondition());
            if (node instanceof WhileLoopTree w) return text(w.getCondition());
            if (node instanceof MethodTree || node instanceof LambdaExpressionTree) break;
            child = node;
        }
        return "";
    }

    private boolean inCondition() {
        Tree child = null;
        for (Tree node : getCurrentPath()) {
            if (node instanceof IfTree i && i.getCondition() == child
                    || node instanceof ConditionalExpressionTree t && t.getCondition() == child
                    || node instanceof SwitchTree s && s.getExpression() == child
                    || node instanceof SwitchExpressionTree x && x.getExpression() == child
                    || node instanceof WhileLoopTree w && w.getCondition() == child
                    || node instanceof DoWhileLoopTree d && d.getCondition() == child
                    || node instanceof ForLoopTree f && f.getCondition() == child) return true;
            if (node instanceof MethodTree || node instanceof LambdaExpressionTree) break;
            child = node;
        }
        return false;
    }

    private void access(Tree node) {
        if (declarations) return;
        TreePath path = getCurrentPath();
        Field f = fields.get(trees.getElement(path));
        if (f == null) return;
        String owner = method();
        while (path.getParentPath().getLeaf() instanceof ArrayAccessTree a && a.getExpression() == path.getLeaf())
            path = path.getParentPath();
        Tree ref = path.getLeaf(), parent = path.getParentPath().getLeaf();
        String kind = "";
        if (parent instanceof AssignmentTree a && a.getVariable() == ref) kind = "assign";
        if (parent instanceof CompoundAssignmentTree a && a.getVariable() == ref) kind = "update";
        if (parent instanceof UnaryTree u && switch (u.getKind()) {
            case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_DECREMENT, POSTFIX_INCREMENT -> true;
            default -> false;
        }) kind = "update";
        if (parent instanceof MemberSelectTree m && MUTATORS.contains(m.getIdentifier().toString())
                && path.getParentPath().getParentPath().getLeaf() instanceof MethodInvocationTree call) {
            kind = "possible mutation";
            parent = call;
        }
        if (!kind.equals("assign")) f.readers.add(owner);
        if (inCondition()) f.guards.add(owner);
        if (kind.isEmpty()) return;
        f.writers.add(owner);
        writes++;
        edges.println(String.join("\t", site(node), owner, kind, f.key, guard(), text(parent)));
    }

    @Override public Void visitIdentifier(IdentifierTree t, Void p) {
        access(t);
        return super.visitIdentifier(t, p);
    }

    @Override public Void visitMemberSelect(MemberSelectTree t, Void p) {
        access(t);
        return super.visitMemberSelect(t, p);
    }

    @Override public Void visitMethodInvocation(MethodInvocationTree t, Void p) {
        if (!declarations && t.getMethodSelect() instanceof MemberSelectTree m
                && ASYNC.contains(m.getIdentifier().toString())) {
            callbacks++;
            edges.println(String.join("\t", site(t), method(), "scheduling", text(m), guard(), text(t)));
        }
        return super.visitMethodInvocation(t, p);
    }

    private void writeFields(PrintWriter out, PrintWriter decisions) {
        Map<String, Set<String>> guards = new TreeMap<>(), effects = new TreeMap<>();
        out.println("declaration\tfield\ttype\twriters\tdirect condition readers\tall readers");
        for (Field f : fields.values()) {
            if (f.writers.isEmpty()) continue;
            if (!f.guards.isEmpty()) conditions++;
            String id = f.key + "@" + f.source;
            for (String m : f.guards) guards.computeIfAbsent(m, k -> new TreeSet<>()).add(id);
            for (String m : f.writers) effects.computeIfAbsent(m, k -> new TreeSet<>()).add(id);
            out.println(String.join("\t", f.source, f.key, f.type, String.join(", ", f.writers),
                    String.join(", ", f.guards), String.join(", ", f.readers)));
        }
        // Co-occurrence is a review hint. It does not imply the branch controls every write.
        decisions.println("method\tfields tested and written\tcondition inputs\tpossible effects");
        for (var entry : guards.entrySet()) {
            Set<String> changed = effects.get(entry.getKey());
            if (changed == null) continue;
            Set<String> feedback = new TreeSet<>(entry.getValue());
            feedback.retainAll(changed);
            decisions.println(String.join("\t", entry.getKey(), String.join(", ", feedback),
                    String.join(", ", entry.getValue()), String.join(", ", changed)));
        }
    }

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[0]);
        List<Path> files = new ArrayList<>();
        for (int i = 1; i < args.length; i++) {
            try (Stream<Path> paths = Files.walk(Path.of(args[i]))) {
                paths.filter(f -> f.toString().endsWith(".java")).sorted().forEach(files::add);
            }
        }
        if (files.isEmpty()) throw new IllegalStateException("No Java sources");
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (var fm = compiler.getStandardFileManager(diagnostics, Locale.ROOT, null);
             var fields = new PrintWriter(Files.newBufferedWriter(out.resolve("fields.tsv")));
             var decisions = new PrintWriter(Files.newBufferedWriter(out.resolve("decisions.tsv")));
             var edges = new PrintWriter(Files.newBufferedWriter(out.resolve("transitions.tsv")))) {
            JavacTask task = (JavacTask)compiler.getTask(null, fm, diagnostics, List.of("-proc:none",
                    "-classpath", Files.readString(out.resolve("analysis.path"))), null, fm.getJavaFileObjectsFromPaths(files));
            List<CompilationUnitTree> units = new ArrayList<>();
            task.parse().forEach(units::add);
            task.analyze();
            var errors = diagnostics.getDiagnostics().stream().filter(d -> d.getKind() == Diagnostic.Kind.ERROR).toList();
            if (!errors.isEmpty()) throw new IllegalStateException(errors.size() + " javac errors: " + errors.get(0));
            Inventory scan = new Inventory(task, edges);
            edges.println("site\tmethod\tkind\ttarget\tnearest lexical guard\texpression");
            for (var unit : units) scan.scan(unit, null);
            scan.declarations = false;
            for (var unit : units) scan.scan(unit, null);
            scan.writeFields(fields, decisions);
            if (edges.checkError() || fields.checkError() || decisions.checkError())
                throw new IOException("Incomplete inventory");
            long written = scan.fields.values().stream().filter(f -> !f.writers.isEmpty()).count();
            System.out.printf("%d sources, %d fields with writers, %d directly tested, %d write sites, %d scheduling sites%n",
                    units.size(), written, scan.conditions, scan.writes, scan.callbacks);
        }
    }
}
