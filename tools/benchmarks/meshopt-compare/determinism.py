"""Run a CRC-producing mesh operation in fresh JVMs at every Milestone A thread count."""
import argparse
import os
import re
import subprocess
import sys


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", nargs=argparse.REMAINDER, help="-- command writing crc32c=01234567 for each output")
    command = parser.parse_args().command
    if command[:1] == ["--"]:
        command = command[1:]
    if not command:
        parser.error("supply a comparison command")
    expected = None
    for threads in dict.fromkeys([1, 2, 8, os.cpu_count() or 1]):
        env = os.environ.copy()
        env["JAVA_TOOL_OPTIONS"] = (env.get("JAVA_TOOL_OPTIONS", "") +
            f" -XX:ActiveProcessorCount={threads} -Djava.util.concurrent.ForkJoinPool.common.parallelism={threads}")
        for repeat in range(1, 4):
            run = subprocess.run(command, env=env, text=True, stdout=subprocess.PIPE)
            if run.returncode:
                sys.stderr.write(run.stdout)
                sys.exit(run.returncode)
            values = re.findall(r"\bcrc32c=([0-9A-Fa-f]{8})\b", run.stdout)
            if not values:
                sys.exit("command emitted no output CRC32C")
            if expected is None:
                expected = values
            if values != expected:
                sys.exit(f"threads={threads} run={repeat}: expected {expected}, got {values}")
            print(f"threads={threads} run={repeat} crc32c={' '.join(values)}", flush=True)


if __name__ == "__main__":
    main()
