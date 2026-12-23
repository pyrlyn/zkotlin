var xs = new List<int>();
for (int i = 0; i < 20000; i++) xs.Add(i);
int s = 0;
for (int i = 0; i < xs.Count; i++) s += xs[i];
Console.Write(s);
Console.Write('\n');
