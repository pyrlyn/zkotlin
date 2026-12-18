using System.Diagnostics;
using System.Reflection;
using System.Runtime.Loader;

// Loads one assembly and calls its entry twice. The first call includes JIT.
// The second call is the same process after that JIT. A full GC runs before
// each call and is not part of the timed interval.
if (args.Length != 1) return 2;
var path = Path.GetFullPath(args[0]);
var dir = Path.GetDirectoryName(path) ?? ".";
var alc = new AssemblyLoadContext("clr-bench");
alc.Resolving += (_, name) =>
{
    var candidate = Path.Combine(dir, name.Name + ".dll");
    return File.Exists(candidate) ? alc.LoadFromAssemblyPath(candidate) : null;
};
var assembly = alc.LoadFromAssemblyPath(path);
var main = assembly.EntryPoint ?? throw new InvalidOperationException("no entry");
var parameters = main.GetParameters();
object?[]? argv = parameters.Length switch
{
    0 => null,
    1 when parameters[0].ParameterType == typeof(string[]) => new object?[] { Array.Empty<string>() },
    _ => throw new InvalidOperationException("unsupported entry")
};

void Measure(string label)
{
    GC.Collect();
    GC.WaitForPendingFinalizers();
    GC.Collect();
    long before = GC.GetTotalAllocatedBytes(false);
    int g0 = GC.CollectionCount(0);
    int g1 = GC.CollectionCount(1);
    int g2 = GC.CollectionCount(2);
    long ticks = Stopwatch.GetTimestamp();
    main.Invoke(null, argv);
    long ns = (Stopwatch.GetTimestamp() - ticks) * 1_000_000_000L / Stopwatch.Frequency;
    Console.Error.WriteLine($"clr-bench {label}_ns={ns}");
    Console.Error.WriteLine($"clr-bench {label}_alloc={GC.GetTotalAllocatedBytes(false) - before}");
    Console.Error.WriteLine($"clr-bench {label}_g0={GC.CollectionCount(0) - g0}");
    Console.Error.WriteLine($"clr-bench {label}_g1={GC.CollectionCount(1) - g1}");
    Console.Error.WriteLine($"clr-bench {label}_g2={GC.CollectionCount(2) - g2}");
    Console.Error.WriteLine($"clr-bench {label}_working_set={Environment.WorkingSet}");
}

Measure("cold");
Measure("warm");
return 0;
