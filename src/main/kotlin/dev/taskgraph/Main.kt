package dev.taskgraph

import kotlin.system.exitProcess

/**
 * Process entry point for the taskgraph CLI.
 */
fun main(args: Array<String>) {
    exitProcess(Cli.execute(args, System.out, System.err))
}
