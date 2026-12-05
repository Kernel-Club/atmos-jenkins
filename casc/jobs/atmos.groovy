// Job DSL: the CI jobs of Atmos. Created by JCasC at every start of Jenkins.

// CICDelivery: one multibranch job for atmos-dev (Jenkinsfile). Every 2 minutes it asks GitHub (with the
// token of atmos-bot13; Jenkins is not reachable from GitHub, so no webhooks) for develop and the pull requests:
// - a pull request runs all checks on the result of the merge with its target and sets its status in GitHub;
// - develop runs all checks and publishes the images to Nexus (Jenkinsfile), which Flux deploys to dev;
// - main runs all checks (the release of the image that passed dev is added with the promotion to prod).
// - feature/* and fix/* are listed but never start by themselves: a developer can run the checks
//   with Build Now before opening a pull request.
// Pull requests from forks are never built (atmos-dev is public: a fork could change the Jenkinsfile
// and run code on this server).
multibranchPipelineJob('CICDelivery') {
  description('CI and delivery of Atmos: checks of every pull request (status in GitHub), images in Nexus for every change of develop, checks of main. Pipeline: Jenkinsfile in atmos-dev.')

  branchSources {
    branchSource {
      source {
        github {
          id('atmos-dev')   // fixed id: the branch jobs and their history are kept across restarts
          repoOwner('Kernel-Club')
          repository('atmos-dev')
          repositoryUrl('https://github.com/Kernel-Club/atmos-dev')
          configuredByUrl(false)
          credentialsId('github-bot')
          traits {
            // Branches: all, then the filter below keeps develop, main, feature/* and fix/*
            // (also when a PR from the branch is open).
            gitHubBranchDiscovery {
              strategyId(3)
            }
            // Pull requests from branches of atmos-dev: the merge with the target branch is built.
            gitHubPullRequestDiscovery {
              strategyId(1)
            }
            // No gitHubForkDiscovery: pull requests from forks are not built.
            headWildcardFilter {
              includes('develop main feature/* fix/* PR-*')
              excludes('')
            }
          }
        }
      }
      // develop, main and the pull requests start by themselves; feature/* and fix/* only by hand (Build Now).
      strategy {
        namedBranchesDifferent {
          namedExceptions {
            ['feature/*', 'fix/*'].each { pattern ->
              named {
                name(pattern)
                props {
                  suppressAutomaticTriggering {}   // default strategy: no automatic build at all
                }
              }
            }
          }
        }
      }
    }
  }

  factory {
    workflowBranchProjectFactory {
      scriptPath('Jenkinsfile')
    }
  }

  triggers {
    periodicFolderTrigger {
      interval('2m')
    }
  }

  // A merged or deleted branch and a closed pull request keep their job (struck through, with the log) for one day,
  // then Jenkins removes it with its workspace.
  orphanedItemStrategy {
    discardOldItems {
      daysToKeep(1)
    }
  }
}

// Dev-Verify: checks of the deployed application (smoke, browser, ZAP), Jenkinsfile.verify in atmos-dev.
// Started by Flux after a successful upgrade of the HelmRelease (Generic Webhook Trigger), or by hand.
// The token of the webhook is a credential (Ansible Vault), so it is not in this file.
pipelineJob('Dev-Verify') {
  description('Checks of the deployed Atmos after every deploy by Flux: smoke tests, Playwright, ZAP baseline. Pipeline: Jenkinsfile.verify in atmos-dev.')

  definition {
    cpsScm {
      scm {
        git {
          remote {
            url('https://github.com/Kernel-Club/atmos-dev.git')
          }
          branch('*/develop')
        }
      }
      scriptPath('Jenkinsfile.verify')
      lightweight(true)
    }
  }

  properties {
    pipelineTriggers {
      triggers {
        genericTrigger {
          // Message of the Flux event, shown as the cause of the build.
          genericVariables {
            genericVariable {
              key('FLUX_MESSAGE')
              value('$.message')
              expressionType('JSONPath')
              regexpFilter('')
              defaultValue('')
            }
          }
          genericRequestVariables {}
          genericHeaderVariables {}
          token('')
          tokenCredentialId('verify-webhook-token')
          causeString('Deployed by Flux: $FLUX_MESSAGE')
          printContributedVariables(false)
          printPostContent(false)
          silentResponse(false)
          shouldNotFlatten(false)
          regexpFilterText('')
          regexpFilterExpression('')
        }
      }
    }
  }
}

pipelineJob('Prod-Verify') {
  description('Check of prod after every release deployed by Flux: smoke tests on atmos.lan. Pipeline: Jenkinsfile.verify of main in atmos-dev, VERIFY_ENV=prod.')

  // The same pipeline as Dev-Verify in the mode prod (the only choice): smoke tests, no Playwright or ZAP on prod.
  parameters {
    choiceParam('VERIFY_ENV', ['prod'], 'Environment to verify')
  }

  definition {
    cpsScm {
      scm {
        git {
          remote {
            url('https://github.com/Kernel-Club/atmos-dev.git')
          }
          branch('*/main')   // the pipeline of the released code
        }
      }
      scriptPath('Jenkinsfile.verify')
      lightweight(true)
    }
  }

  properties {
    pipelineTriggers {
      triggers {
        genericTrigger {
          // Message of the Flux event, shown as the cause of the build.
          genericVariables {
            genericVariable {
              key('FLUX_MESSAGE')
              value('$.message')
              expressionType('JSONPath')
              regexpFilter('')
              defaultValue('')
            }
          }
          genericRequestVariables {}
          genericHeaderVariables {}
          token('')
          tokenCredentialId('prod-verify-webhook-token')   // its own token: Flux of prod starts only this job
          causeString('Released by Flux: $FLUX_MESSAGE')
          printContributedVariables(false)
          printPostContent(false)
          silentResponse(false)
          shouldNotFlatten(false)
          regexpFilterText('')
          regexpFilterExpression('')
        }
      }
    }
  }
}
