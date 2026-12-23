long s = 0;
for (int i = 0; i < 1000000; i++)
    unchecked { s = s + (long)i * 1103515245L + 12345L; }
Console.Write(s);
Console.Write('\n');
