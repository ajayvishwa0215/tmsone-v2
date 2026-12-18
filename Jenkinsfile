pipeline {
  agent any
  options {
    disableConcurrentBuilds()
    timeout(time: 90, unit: 'MINUTES')
    skipDefaultCheckout(true)
  }
  parameters {
    string(name: 'REGISTRY_PATH', defaultValue: 'registry.example.com/transport', description: 'Registry host and project, without scheme or trailing slash')
    booleanParam(name: 'PUBLISH_IMAGES', defaultValue: false, description: 'Push after all four builds succeed using the approved agent registry login')
  }
  stages {
    stage('Checkout') {
      steps {
        deleteDir()
        checkout scm
        script {
          env.TMSONE_RELEASE_TAG = "b${env.BUILD_NUMBER}-" + sh(script: 'git rev-parse --short=12 HEAD', returnStdout: true).trim()
          env.TMSONE_REGISTRY = params.REGISTRY_PATH.trim()
        }
      }
    }
    stage('Validate source') {
      steps {
        sh '''
          set -eu
          node --version
          docker version
          node scripts/test-dyna-questions.mjs
          node scripts/test-dyna-speech-parts.mjs
          node scripts/test-release.mjs
          node deployment/release.mjs render tmsone.env.example
        '''
      }
    }
    stage('Build API, UI and Dyna workers') {
      environment { DOCKER_BUILDKIT = '1' }
      steps { sh 'node deployment/release.mjs build tmsone.env.example' }
    }
    stage('Publish images') {
      when { expression { return params.PUBLISH_IMAGES } }
      steps { sh 'node deployment/release.mjs push tmsone.env.example' }
    }
    stage('Record release') {
      steps { archiveArtifacts artifacts: 'run/images.txt,run/image-ids.txt', fingerprint: true }
    }
  }
}
