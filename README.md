# atmos-jenkins

Jenkins platform of **Atmos** on-premise: image, plugins, configuration as code and jobs. Jenkins starts fully configured, without the setup wizard or manual steps.

```text
atmos-jenkins (this repository, release tag)
  └─ atmos-ansible (roles/jenkins) clones the tag on the jenkins server
       ├─ builds the image atmos-jenkins:<commit>
       ├─ places the secrets from Ansible Vault as read-only files (/run/secrets)
       └─ runs the container → JCasC applies casc/jenkins.yaml and creates the jobs at every start
```

## Contents

| Path | What it does |
|---|---|
| `Dockerfile` | Pinned Jenkins LTS, Docker CLI (builds use the Docker Engine of the server through its socket), the plugins and the JCasC file |
| `plugins.txt` | All plugins with their dependencies, pinned like a lock file |
| `casc/jenkins.yaml` | Configuration as code (JCasC): security, executor, URL, credentials, appearance |
| `casc/jobs/atmos.groovy` | The jobs of Atmos (Job DSL) |
| `theme/` | Atmos colors and logo (CSS on top of the dark theme) |

## Release path

From a merge in `develop` to prod: who acts at each step.

```mermaid
flowchart TB
    subgraph DEV["1 · develop → dev (automatic)"]
        direction LR
        pr["<b>CICDelivery</b> · pull request<br/>checks → status pr-merge"]
        ci["<b>CICDelivery</b> · develop<br/>checks, build, scan<br/>→ Nexus 1.0.N-sha"]
        fd["<b>Flux</b><br/>commit Deploy 1.0.N-sha<br/>upgrade dev"]
        vd["<b>Dev-Verify</b><br/>smoke, Playwright, ZAP"]
        bot["<b>atmos-bot13</b><br/>status atmos/dev-verify<br/>opens release PR"]
        pr --> ci --> fd -- "webhook" --> vd --> bot
    end
    subgraph PROD["2 · main → prod (approved)"]
        direction LR
        gate["<b>You</b><br/>approve and merge<br/>the release PR"]
        rel["<b>CICDelivery</b> · main<br/>1.0.N-sha → 1.0.N<br/>same digest, tag v1.0.N"]
        fp["<b>Flux</b><br/>commit Deploy 1.0.N<br/>upgrade prod"]
        vp["<b>Prod-Verify</b><br/>smoke"]
        gate --> rel --> fp -- "webhook" --> vp
    end
    DEV -- "release PR" --> PROD

    classDef jenkins fill:#1f3b5c,stroke:#4a90d9,color:#fff
    classDef flux fill:#2d4a2d,stroke:#5cb85c,color:#fff
    classDef bot fill:#4a3b1f,stroke:#d9a84a,color:#fff
    classDef human fill:#5c1f3b,stroke:#d94a90,color:#fff
    class pr,ci,vd,rel,vp jenkins
    class fd,fp flux
    class bot bot
    class gate human
```

Colors: blue Jenkins, green Flux, amber the bot, red the human decision. The release PR requires `pr-merge`, `atmos/dev-verify` and one approval.

| Actor | Does | Never does |
|---|---|---|
| Jenkins | checks, builds, publishes images, verifies deploys, release tags | touch the cluster or `atmos-k8s` |
| Flux | picks new tags, commits them to `atmos-k8s`, upgrades dev and prod, calls the verify jobs | build or tag images |
| `atmos-bot13` | identity of the automation in GitHub: statuses, release PR, `v*` tags, `Deploy` commits | approve a release |
| You | review and merge pull requests; approve each release | push to `main` |

A release is the image that passed dev, under a second tag: built once, deployed twice.

## Jobs

| Job | Started by | Runs |
|---|---|---|
| `CICDelivery` | scan of `atmos-dev` every 2 minutes (multibranch, token of `atmos-bot13`) | `Jenkinsfile`: pull requests (checks, status `pr-merge`), `develop` (checks, publish), `main` (release); `feature/*`, `fix/*` only by hand |
| `Dev-Verify` | webhook of Flux after an upgrade of dev | `Jenkinsfile.verify` of `develop`: smoke, Playwright, ZAP; status and release PR |
| `Prod-Verify` | webhook of Flux after an upgrade of prod | `Jenkinsfile.verify` of `main` with `VERIFY_ENV=prod`: smoke |

Merged or deleted branches and closed pull requests stay one day; pull requests from forks are never built. Each webhook has its own token.

## Configuration

| Setting | Value |
|---|---|
| Users | Only `admin`; no sign-up, no anonymous access |
| Security | CSRF protection on; inbound agent port off |
| Builds | One executor; every step in a temporary container that sees only its workspace; shared scanner caches in `jenkins_home/tool-caches` |
| URL | `https://jenkins.atmos.lan/` (Traefik on `nexus-traefik`) |
| Appearance | Dark theme with the Atmos colors and logo, "Atmos CI"; Pipeline Graph View |
| Metrics | `/prometheus/` without login; Traefik allows it only from the Mac |

Changes in the web interface are overwritten at the next start: the configuration lives only in this repository (*Manage Jenkins → Configuration as Code → Documentation* lists the keys).

## Secrets

This repository contains no secrets. `casc/jenkins.yaml` refers to them as `${NAME}`; the values are in Ansible Vault in `atmos-ansible` and reach Jenkins as files in `/run/secrets`.

| Variable | Used for |
|---|---|
| `JENKINS_ADMIN_PASSWORD` | password of `admin` |
| `NEXUS_PUSH_PASSWORD` | credential `nexus-push` |
| `SONAR_TOKEN` | credential `sonar-token` |
| `GITHUB_BOT_TOKEN` | credential `github-bot`: fine-grained token of `atmos-bot13`, `atmos-dev` only (contents, statuses, pull requests) |
| `VERIFY_WEBHOOK_TOKEN` | credential `verify-webhook-token`: starts `Dev-Verify` |
| `PROD_VERIFY_WEBHOOK_TOKEN` | credential `prod-verify-webhook-token`: starts `Prod-Verify` |

## Release a new platform version

1. Change the files in a `feature/*` or `fix/*` branch and open a Pull Request.
2. To test before the merge, set `jenkins_platform_version` in `atmos-ansible` (`group_vars/all/versions.yml`) to the branch and run `ansible-playbook site.yml --tags jenkins`.
3. After the merge, tag `main` (`v0.x.y`), set `jenkins_platform_version` to the tag and run the playbook again.

Ansible builds a new image only for a new commit; the build history in the `jenkins_home` volume is kept.

## Update the plugins

Plugins get security fixes often. To update, list the latest versions of the direct plugins with the image of the pinned Jenkins version and replace `plugins.txt` with the result:

```bash
ssh atmos-jenkins
sudo docker run --rm jenkins/jenkins:2.580.2-lts-jdk21 jenkins-plugin-cli --no-download --list \
  --plugins configuration-as-code workflow-aggregator git credentials docker-workflow locale dark-theme simple-theme-plugin job-dsl prometheus warnings-ng htmlpublisher generic-webhook-trigger pipeline-graph-view github-branch-source
```

Copy the list under "All requested plugins" in the format `<id>:<version>`, then release as above. Jenkins shows the plugins with known vulnerabilities under *Manage Jenkins*.

## Security

- Jenkins does CI only: no kubeconfig and no write access to `atmos-k8s` (it reads the public chart for the configuration scan).
- The Docker socket gives Jenkins root rights on the `jenkins` server only, not on Nexus or Traefik.
- Jenkins is reachable only through Traefik: `ufw` on `jenkins` accepts port 8080 only from `nexus-traefik`.

## Related

| Repository | Role |
|---|---|
| [atmos-dev](https://github.com/Kernel-Club/atmos-dev) | Application, `Jenkinsfile` and on-premise docs (`docs/on-premise/`) |
| [atmos-ansible](https://github.com/Kernel-Club/atmos-ansible) | Creates the servers and deploys this platform (`roles/jenkins/`) |
| [atmos-k8s](https://github.com/Kernel-Club/atmos-k8s) | Flux deploys the published images |

Branching: `main` + `feature/*` / `fix/*` with a Pull Request ([branching model](https://github.com/Kernel-Club/atmos-dev/blob/develop/docs/on-premise/branching-model.md)).
