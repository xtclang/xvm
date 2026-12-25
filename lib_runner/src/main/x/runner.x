/**
 * This is an application intended to be hosted in "Container 0" for the purpose of running
 * additional applications (such as module test-runs) that can be loaded dynamically.
 *
 * To run the server and interactive client from the `manualTests` directory, use two terminal
 * tabs:
 *
 *     xtc run -L build/xtc/main/lib runner.xtclang.org
 *
 *     xtc run runner_client.xtclang.org http://localhost:8080
 */
@web.WebApp
module runner.xtclang.org {
    package web   import web.xtclang.org;
    package xenia import xenia.xtclang.org;

    import ecstasy.lang.src.Compiler;

    import ecstasy.mgmt.BasicResourceProvider;
    import ecstasy.mgmt.Container;
    import ecstasy.mgmt.ModuleRepository;
    import ecstasy.mgmt.ResourceProvider;
    import ecstasy.maps.HashMap;

    import ecstasy.reflect.Injector;
    import ecstasy.reflect.ModuleTemplate;

    import web.Get;
    import web.Post;
    import web.Produces;
    import web.WebService;
    import web.http.HostInfo;

    /**
     * Start the HTTP endpoint. Native callers should invoke [registerTask] and [startTask]
     * directly.
     */
    void run(String[] args=["localhost:8080/8090", "localhost:8080/8090"]) {
        String routeString = args.size > 0 ? args[0] : "localhost:8080/8090";
        String bindString  = args.size > 1 ? args[1] : "localhost:8080/8090";

        HostInfo route   = hostOf(routeString);
        HostInfo binding = hostOf(bindString);
        xenia.createServer(this, route=route, binding=binding);

        @Inject Console console;
        String portSuffix = route.httpPort == 80 ? "" : $":{route.httpPort}";
        console.print($"Runner is listening at http://{route.host}{portSuffix}");

        private HostInfo hostOf(String addressString) {
            if (Int portOffset := addressString.indexOf(":")) {
                String portsString = addressString.substring(portOffset + 1);
                addressString      = addressString[0 ..< portOffset];

                assert Int slashOffset := portsString.indexOf("/") as "Ports are missing";

                UInt16 httpPort  = new UInt16(portsString[0 ..< slashOffset]);
                UInt16 httpsPort = new UInt16(portsString.substring(slashOffset + 1));
                return new HostInfo(addressString, httpPort, httpsPort);
            }
            return new HostInfo(addressString);
        }
    }

    /**
     * Register a task for the supplied module.
     *
     * @param template    the module to run
     * @param repository  the repository used to resolve the module's dependencies
     * @param consoleId   the optional ID of the named native console resource
     * @param rootDir     the optional file-system root for the task
     * @param method      (optional) the name of the method to invoke in the module; `run` by default
     * @param args        (optional) the argument array to pass to that method; `Null` to pass none
     * @param names       (optional) the names of the task's `String` and `List<String>` injections,
     *                    each with its value at the same index of `values`; a name repeated for
     *                    each of a list's values
     * @param values      (optional) the values of the injections that `names` names
     *
     * A task registered here, by the native host, gets the runner's own resources besides its
     * own (see [TaskResourceProvider]); one that the web API submits gets only the basic ones.
     *
     * @return the task identifier
     */
    Int registerTask(ModuleTemplate template, ModuleRepository repository, Int? consoleId,
                     String? rootDir = Null, String method = "run", String[]? args = Null,
                     String[] names = [], String[] values = []) =
            TaskRegistry.registerTask(template, repository, consoleId, hosted=True,
                                      rootDir=rootDir, method=method, args=args, names=names,
                                      values=values);

    /**
     * Start the identified task.
     *
     * @return the task's integer result, or zero if it completed without one
     * @return the task failure text, or an empty string if it completed normally
     */
    Tuple<Int, String> startTask(Int id) = TaskRegistry.startTask(id);

    /**
     * @return a human-readable task status
     */
    String taskStatus(Int id) = TaskRegistry.taskStatus(id);

    /**
     * Stop the identified task's container.
     */
    void killTask(Int id) = TaskRegistry.killTask(id);

    /**
     * Delete the file-system root allocated to the identified task.
     */
    void deleteTaskDirectory(Int id, String moduleName) =
            TaskRegistry.deleteTaskDirectory(id, moduleName);

    /**
     * Task registry singleton service.
     */
    static service TaskRegistry {
        private Map<Int, Task> tasks = new HashMap();

        private Int nextTaskId = 1;

        /**
         * Implementation of the `registerTask` API; `hosted` tells whether the native host
         * registered the task, which then gets the runner's own resources.
         */
        Int registerTask(ModuleTemplate template, ModuleRepository repository, Int? consoleId,
                         Boolean retainStore = True, Boolean hosted = False, String? rootDir = Null,
                         String method = "run", String[]? args = Null, String[] names = [],
                         String[] values = []) {
            assert names.size == values.size;
            Int  id   = nextTaskId++;
            Task task = new Task(id, template, repository, consoleId, retainStore, hosted, rootDir,
                                 method, args, names, values);
            tasks[id] = task;
            return id;
        }

        /**
         * Implementation of the `startTask` API. It's marked as `@Concurrent` to allow [killTask()]
         * to enter the registry service while waiting for the task's completion.
         */
        @Concurrent
        Tuple<Int, String> startTask(Int id) = taskFor(id).start();

        /**
         * Implementation of the `taskStatus` API.
         */
        String taskStatus(Int id) {
            if (Task task := findTask(id)) {
                return task.status;
            }
            return "terminated";
        }

        /**
         * Implementation of the `killTask` API.
         */
        void killTask(Int id) = taskFor(id).kill();

        /**
         * Remove the identified task from the registry.
         */
        void unregisterTask(Int id) = tasks.remove(id);

        /**
         * Register and start a task requested through the web API. Note, that the file store is
         * immediately removed upon the task completion.
         */
        Int submitTask(String moduleName, ModuleRepository repository) {
            Int id = registerTask(repository.getResolvedModule(moduleName), repository, Null,
                                  retainStore=False);
            taskFor(id).start^();
            return id;
        }

        /**
         * Delete the file-system root allocated to the identified task.
         */
        void deleteTaskDirectory(Int id, String moduleName) {
            assert !findTask(id);

            taskRoot().dirFor(taskDirectoryName(moduleName, id)).deleteRecursively();
        }

        /**
         * Implementation of the `runningTasks` through web API.
         */
        String runningTasks() {
            StringBuffer listing = new StringBuffer();
            for (Task task : tasks.values) {
                if (String description := task.runningDescription()) {
                    if (!listing.empty) {
                        listing.add('\n');
                    }
                    listing.addAll(description);
                }
            }
            return listing.empty ? "No running tasks" : listing.toString();
        }

        /**
         * @return True iff the identified task remains registered
         * @return (conditional) the registered task
         */
        private conditional Task findTask(Int id) {
            if (Task task := tasks.get(id)) {
                return True, task;
            }
            assert 0 < id < nextTaskId as $"Unknown task {id}";
            return False;
        }

        /**
         * @return a registered task, asserting that it is still available
         */
        private Task taskFor(Int id) {
            assert Task task := findTask(id) as $"Task {id} has terminated";
            return task;
        }
    }

    /**
     * State and control for one application container.
     */
    service Task(Int id, ModuleTemplate template, ModuleRepository repository, Int? consoleId,
                 Boolean retainStore, Boolean hosted, String? rootDir, String method,
                 String[]? args, String[] names, String[] values) {
        private Container? container;

        private Time? started;

        private Boolean running;

        String status.get() = running ? "running" : "stopped";

        conditional String runningDescription() {
            if (!running) {
                return False;
            }

            assert Time started ?= this.started;
            @Inject Clock clock;
            return True, $"{id} {template.qualifiedName} processing: {clock.now - started} sec";
        }

        Tuple<Int, String> start() {
            assert container == Null;

            @Inject Clock clock;
            started = clock.now;

            // a task that cannot start ends here, and is unregistered so its directory can be
            // deleted; once started, the completion handler below does the same
            try {
                Directory taskDir;
                if (String path ?= rootDir) {
                    @Inject FileStore storage;
                    taskDir = storage.dirFor(new Path(path)).ensure();
                } else {
                    taskDir = taskRoot().dirFor(taskDirectoryName(template.name, id)).ensure();
                }

                BufferedConsole? bufferedConsole = Null;
                Console          taskConsole;
                if (Int consoleId ?= this.consoleId) {
                    @Inject(resourceName=$"console_{consoleId}") Console console;
                    taskConsole = console;
                } else {
                    @Inject Console console;
                    bufferedConsole = new BufferedConsole($"{id}> ", console);
                    taskConsole = &bufferedConsole.maskAs(Console);
                }

                ResourceProvider injector = new TaskResourceProvider(taskDir, taskConsole,
                                                                     repository, names, values,
                                                                     hosted);

                container = new Container(template, Lightweight, repository, injector);
                running   = True;

                // the host decides from the method's signature whether an argument array is passed
                Tuple callArgs = args == Null ? () : (args);

                @Future Tuple<Int, String> completion;
                @Future Tuple              outcome = container.as(Container).invoke(method, callArgs);
                &outcome.whenComplete((tuple, exception) -> {
                    Int    result  = 0;
                    String failure = "";
                    if (exception == Null) {
                        if (tuple != Null && !tuple.empty && tuple[0].is(Int)) {
                            result = tuple[0].as(Int);
                        }
                        bufferedConsole?.flush();
                    } else {
                        failure = exception.toString();
                        taskConsole.print($"Unhandled exception: {failure}");
                    }

                    // as on the command line, the program ends once its services have nothing left
                    // to do: a service still at work, or waiting to be called back, keeps it going
                    // until it is killed
                    endWhenIdle(() -> {
                        running    = False;
                        container  = Null;
                        completion = (result, failure);
                        TaskRegistry.unregisterTask^(id);

                        if (!retainStore) {
                            TaskRegistry.deleteTaskDirectory^(id, template.name);
                        }
                    });
                });
                return completion;
            } catch (Exception e) {
                running   = False;
                container = Null;
                TaskRegistry.unregisterTask(id);
                if (!retainStore) {
                    TaskRegistry.deleteTaskDirectory(id, template.name);
                }
                throw e;
            }

            /**
             * Call the specified function once the task's container is idle, and kill the
             * container then, so that nothing of the program runs after it has ended, not even a
             * daemon alarm; one already killed has ended.
             */
            void endWhenIdle(function void () end) {
                if (Container container ?= this.container, running) {
                    switch (container.statusIndicator) {
                    case Busy, BusyWaiting:
                        @Inject Clock clock;
                        clock.schedule(clock.now + Duration.ofMillis(10), () -> endWhenIdle(end));
                        return;

                    case Idle, IdleWaiting:
                        running = False;
                        container.kill();
                        break;

                    default:
                        break;
                    }
                }
                end();
            }
        }

        void kill() {
            if (Container container ?= this.container, running) {
                container.kill();
                running = False;
            }
        }
    }

    /**
     * A Console that buffers incomplete lines and identifies every output line with the specified
     * prefix.
     */
    service BufferedConsole(String prefix, Console console)
            implements Console {
        private StringBuffer line = new StringBuffer();

        @Override
        void print(Object object = "", Boolean suppressNewline = False) {
            line.append(object);
            if (!suppressNewline) {
                console.print(prefix + line.toString());
                line.clear();
            }
        }

        /**
         * Flush an incomplete line.
         */
        void flush() {
            if (!line.empty) {
                console.print(prefix + line.toString());
                line.clear();
            }
        }

        @Override
        String readLine(String prompt = "", Boolean suppressEcho = False) {
            throw new Unsupported();
        }
    }

    /**
     * The HTTP surface over the task registry.
     */
    @WebService("/")
    service Api {
        @Post("run{/moduleName}")
        Int runModule(String moduleName) {
            @Inject("repository") ModuleRepository repository;
            return TaskRegistry.submitTask(moduleName, repository);
        }

        @Get("tasks")
        @Produces(Text)
        String tasks() = TaskRegistry.runningTasks();

        @Get("task{/id}")
        @Produces(Text)
        String status(Int id) {
            try {
                return TaskRegistry.taskStatus(id);
            } catch (IllegalState e) {
                return e.message;
            }
        }

        @Post("task{/id}/kill")
        @Produces(Text)
        String kill(Int id) {
            try {
                TaskRegistry.killTask(id);
                return TaskRegistry.taskStatus(id);
            } catch (IllegalState e) {
                return e.message;
            }
        }
    }

    /**
     * Provides the task-specific file system and console to every task. A task that the web API
     * submits gets the basic resources besides, and nothing else.
     *
     * A task that the native host registers, `hosted`, gets the task's own `String` and
     * `List<String>` injections, the repository that the task's module is resolved from, a
     * compiler, the linker, the runtime's `xvm.` system properties, as a command line's run has
     * them, and itself as the `Injector`, as a module that runs other modules, such as the xunit
     * engine, needs them. The rest are the runner's own container's, as a command line's run has
     * them all: its algorithms, network and key store too, which a module's tests may inject. Its
     * file system is still the task's own, not the runner's.
     */
    service TaskResourceProvider(Directory taskDir, Console console, ModuleRepository repository,
                                 String[] names, String[] values, Boolean hosted)
            extends BasicResourceProvider {
        @Lazy FileStore store.calc() = new ecstasy.fs.DirectoryFileStore(taskDir);

        /**
         * @return the values that the task injects as `name`, in their order
         */
        String[] injected(String name) {
            String[] found = new String[];
            for (Int i : 0 ..< names.size) {
                if (names[i] == name) {
                    found.add(values[i]);
                }
            }
            return found.freeze(inPlace=True);
        }

        @Override
        Supplier getResource(Type type, String name) {
            switch (type.isNullable() ?: type, name) {
            case (Console, "console"):
                return console;

            case (FileStore, "storage"):
                return &store.maskAs(FileStore);

            case (Directory, "rootDir"):
            case (Directory, "homeDir"):
            case (Directory, "curDir"):
                Directory root = store.root;
                return &root.maskAs(Directory);

            case (Directory, "tmpDir"):
                Directory temp = store.root.dirFor(".temp").ensure();
                return &temp.maskAs(Directory);
            }

            if (!hosted) {
                return super(type, name);
            }

            switch (type.isNullable() ?: type, name) {
            case (String, _):
                // the last value, as a command line's run takes it from an injection given twice
                String[] found = injected(name);
                if (!found.empty) {
                    return found[found.size - 1];
                }
                break;

            case (List<String>, _):
                String[] found = injected(name);
                if (!found.empty) {
                    return found;
                }
                break;

            case (ModuleRepository, "repository"):
                return repository;

            case (Compiler, "compiler"):
                return (Inject.Options opts) -> {
                    @Inject(opts=opts) Compiler compiler;
                    return compiler;
                };

            case (Container.Linker, "linker"):
                @Inject Container.Linker linker;
                return linker;

            case (Map<String, String>, "properties"):
                @Inject Map<String, String> properties;
                return properties;

            case (Injector, _):
                return &this.maskAs(Injector);
            }
            @Inject Injector injector;
            return (Inject.Options opts) -> injector.inject(type, name, opts);
        }
    }

    /**
     * @return the directory containing all task file-system roots
     */
    static Directory taskRoot() {
        @Inject Directory curDir;
        return curDir.dirFor(".runner");
    }

    /**
     * Compute the file-system root name for a task.
     */
    static String taskDirectoryName(String moduleName, Int id) = $"{moduleName}_{id}";
}
