## Introduction

This is the Ecstasy Development Kit (XDK).

* The Ecstasy project is on GitHub at
  [https://github.com/xtclang/xvm](https://github.com/xtclang/xvm).

* The Ecstasy blog is at
  [https://xtclang.blogspot.com/](https://xtclang.blogspot.com/).

Ecstasy is a general purpose programming language. The XDK includes the
necessary tools to build and run Ecstasy applications.

## Configuring

Add the `xdk/bin` directory, which holds the `xtc`, `xcc` and `xec`
commands (`xtc.bat`, `xcc.bat` and `xec.bat` on Windows), to the path of
the current terminal or command window:

* macOS and Linux: `export PATH="$HOME/xdk/bin:$PATH"`

* Windows: `set PATH=%ProgramFiles%\xdk\bin;%PATH%`

(The above assumes that the XDK was unzipped to `xdk` under the user home
directory on macOS or Linux, or under the "Program Files" directory on
Windows. The zip unpacks to a directory named after its version, such as
`xdk-0.5.0`; rename it, or adjust the command accordingly.)

To avoid this step in each new terminal or command window, add the
`xdk/bin` directory to your operating system's permanent path.

On macOS and Linux, Homebrew installs the XDK with its commands on the
path: `brew install xtclang/xvm/xdk`.

## Compiling

The `xcc` command is used to compile `.x` source code files (for an entire
module, or even multiple modules) into an `.xtc` file.

After configuring, change the directory to `xdk/examples` and compile the
"Hello World!" example, located in the HelloWorld.x source file:

    cd ~/xdk/examples
    xcc HelloWorld

Or on Windows:

    c:
    cd "\program files\xdk\examples"
    xcc HelloWorld

Successful compilation will produce a corresponding `.xtc` binary file.

For more information, run: `xcc -help`

## Executing

The `xec` command (pronounced "exec") is used to execute a compiled
`.xtc` file.

After compiling, execute the "Hello World!" example:

    xec HelloWorld

For more information, run: `xec -help`

## Miscellaneous command line information

The command line tools rely on Java to be already installed and available.
The required version is Java 25 (or later).

Each of the above tools supports the `--help` and `-v`/`--verbose` options.

## XDK layout

* `./bin` - command line tools and the configuration scripts
* `./doc` - wiki documentation
* `./examples` - pre-packaged working example code
* `./lib` - the repository directory for all XDK-included modules
* `./javatools` - the Java implementations of the Ecstasy tool-chain,
  including the command-line compiler and runtime implementations

