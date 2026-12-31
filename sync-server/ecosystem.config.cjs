module.exports = {
  apps: [
    {
      name: 'velox-sync',
      script: './server.js',
      cwd: __dirname,
      instances: 1,
      exec_mode: 'fork',
      autorestart: true,
      watch: false,
      max_memory_restart: '256M',
      exp_backoff_restart_delay: 200,
      kill_timeout: 5000
    }
  ]
};
