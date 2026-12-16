# Class and method names stay readable: the code is public, so renaming would hide nothing, and readable
# names keep crash logs and scripts/check-dex.py's namespace check meaningful.
-dontobfuscate

# Line numbers in a stack trace someone pastes into an issue.
-keepattributes SourceFile,LineNumberTable
