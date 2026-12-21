This directory contains the command line tools:

* `xtc` - the Ecstasy command: `xtc build` compiles Ecstasy source (`.x`)
  into a module (`.xtc`), and `xtc run` executes a module
* `xcc` and `xec` - the legacy names of `xtc build` and `xtc run`

The XDK's distribution has them as scripts, with `.bat` files for
Windows, and doesn't ship this README or the `cfg_*` scripts below. The
scripts make native launchers instead; if the commands are not already
present in this directory, then execute the shell/command file
appropriate to the OS:

* macOS:  `. cfg_macos.sh`
* Linux:  `. cfg_linux.sh`
* Windows:  `cfg_windows.cmd`

This command will create the command line tool executable files
for the specified operating system.

To override the configuration of a launcher file, for example `xcc`,
create a correspondingly named `xcc.cfg` file in this directory, and
specify any of the following key/value pairs, changing the values to
meet your requirements:

    exec = java
    opts = -ea
    jar  = ../javatools/javatools.jar

So, for example, if the `java` executable is not in the path, but rather
is located at `~/jdk/jre/bin`, then create a configuration file in the
`xdk/bin` directory for each command (`xcc.cfg`, `xec.cfg`)
that contains this one line:

    exec=~/jdk/jre/bin/java

Some operating systems may disallow the executable files that you
build, download, or unzip (etc.) from running without explicit
security permissions. If you encounter this:

* On macOS, run the blocked command once, then open `System Settings`,
  select `Privacy & Security`, and under `Security` select `Open Anyway`
  for the blocked command.

* On Windows, an anti-virus tool may warn of or block the use of
  these executable files if they are not signed. If necessary,
  anti-virus software instructions to exempt these specific files.       
  