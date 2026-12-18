// CI pipeline: build, test, SBOM, image scan, publish. Deployment is GitOps (Argo CD).
pipeline {
  agent any
  options { timestamps(); timeout(time: 60, unit: 'MINUTES') }
  environment { REGISTRY = 'registry.example.com/ecm' }
  stages {
    stage('Backend: test') {
      steps { dir('backend') { sh 'mvn -B verify' } }
      post { always { junit 'backend/target/surefire-reports/*.xml' } }
    }
    stage('Frontend: typecheck, unit, build') {
      steps {
        dir('frontend') {
          sh 'npm ci --no-audit'
          sh 'npm run typecheck'
          sh 'npm test --workspace @ecm/shared'
          sh 'npm run build --workspace @ecm/web-portal'
        }
        dir('frontend/apps/mobile-app') { sh 'npm ci --no-audit && npx tsc --noEmit' }
      }
    }
    stage('Policies') {
      steps { sh 'docker run --rm -v $PWD/deploy/opa:/p openpolicyagent/opa:1.4.2 test /p' }
    }
    stage('Images, SBOM, scan') {
      steps {
        sh 'docker build -t $REGISTRY/backend:$GIT_COMMIT backend'
        sh 'docker build -t $REGISTRY/web:$GIT_COMMIT frontend'
        sh 'syft $REGISTRY/backend:$GIT_COMMIT -o cyclonedx-json > sbom-backend.json'
        sh 'syft $REGISTRY/web:$GIT_COMMIT -o cyclonedx-json > sbom-web.json'
        sh 'grype $REGISTRY/backend:$GIT_COMMIT --fail-on high'
        sh 'grype $REGISTRY/web:$GIT_COMMIT --fail-on high'
      }
      post { always { archiveArtifacts artifacts: 'sbom-*.json' } }
    }
    stage('Publish (signed)') {
      when { branch 'main' }
      steps {
        sh 'docker push $REGISTRY/backend:$GIT_COMMIT && docker push $REGISTRY/web:$GIT_COMMIT'
        sh 'cosign sign --yes $REGISTRY/backend:$GIT_COMMIT && cosign sign --yes $REGISTRY/web:$GIT_COMMIT'
      }
    }
  }
}
