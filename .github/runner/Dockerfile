# A GitHub Actions runner for xtclang/xvm on a machine of our own (runners.sh): the playbook image
# (lang/intellij-plugin/container/Containerfile: Ubuntu 24.04, JDK 25, Xvfb, openbox, fonts, build tools, the playbook
# user) with GitHub's runner in it, which runs as that user. So a job that runs on it finds what the playbook container
# has, and in-container.sh runs here as it does there, without a container in the container.
ARG BASE=localhost/xvm-playbook:latest
FROM ${BASE}

# the runner's release and the SHA-256 its release notes give for linux-x64. GitHub refuses jobs to a runner that is too
# old, and an ephemeral runner doesn't update itself (--disableupdate), so a new release means a new image
ARG RUNNER_VERSION=2.339.0
ARG RUNNER_SHA256=f0838d46be1acab720e7d01fdb60ff7b3b5b6c763c3de9d045aadfcbbb4a1599

USER root
# what the jobs use beside the playbook image's tools: sudo for their apt-get, python3 and jq in their scripts, zstd for
# actions/cache
RUN apt-get update && apt-get install -y --no-install-recommends sudo python3 jq zstd \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /home/playbook/actions-runner
RUN curl -fsSL -o runner.tar.gz \
        "https://github.com/actions/runner/releases/download/v${RUNNER_VERSION}/actions-runner-linux-x64-${RUNNER_VERSION}.tar.gz" \
    && echo "${RUNNER_SHA256}  runner.tar.gz" | sha256sum -c - \
    && tar -xzf runner.tar.gz && rm runner.tar.gz \
    && apt-get update && ./bin/installdependencies.sh \
    && rm -rf /var/lib/apt/lists/*

# a job runs as the playbook user, as in-container.sh does after it hands over: sudo for the jobs that install packages,
# and the directories in-container.sh uses, the playbook user's from the start, so that it needs no root to hand them
# over. /gradle is a slot's volume, which takes this owner when it is created
RUN echo 'playbook ALL=(ALL) NOPASSWD:ALL' > /etc/sudoers.d/playbook && chmod 440 /etc/sudoers.d/playbook \
    && mkdir -p /work /out /gradle /run/dbus /home/playbook/.m2 /home/playbook/_work/_tool \
    && chown -R playbook:playbook /home/playbook /work /out /gradle /run/dbus

COPY --chmod=755 entrypoint.sh /usr/local/bin/xvm-runner
USER playbook
ENTRYPOINT ["/usr/local/bin/xvm-runner"]
