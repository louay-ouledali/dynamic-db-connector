// This file can be replaced during build by using the `fileReplacements` array.
// `ng build` replaces `environment.ts` with `environment.prod.ts`.

export const environment = {
  production: false,
  apiUrl: '/api',
  // PowerBI configuration
  powerBi: {
    // User Management dashboard
    userManagement: {
      // Use ONE of the following approaches:
      // 1) Simple iframe (Publish to web):
      iframeUrl: 'https://app.powerbi.com/view?r=eyJrIjoiM2EzZGEzODktMzRjNC00NmJmLWEzOWItZTM0MDRiYjFhNzliIiwidCI6ImRiZDY2NjRkLTRlYjktNDZlYi05OWQ4LTVjNDNiYTE1M2M2MSIsImMiOjl9&pageName=6aee62e67be65e7c5dde&hideNav=true&refreshCache=true',
      // 2) Secure embed via SDK (requires backend to fetch embedUrl + accessToken):
      // id: '',
      // embedUrl: '',
      // accessToken: ''
    },
    // Error Management dashboard
    errorManagement: {
      iframeUrl: 'https://app.powerbi.com/view?r=eyJrIjoiM2EzZGEzODktMzRjNC00NmJmLWEzOWItZTM0MDRiYjFhNzliIiwidCI6ImRiZDY2NjRkLTRlYjktNDZlYi05OWQ4LTVjNDNiYTE1M2M2MSIsImMiOjl9&pageName=5bbdad6bb2262db7a712&hideNav=true&refreshCache=true',
    },
    // Insights dashboard
    insights: {
      // Power BI "Publish to web" URL - showing only page 4 with ALL navigation elements hidden
      iframeUrl: 'https://app.powerbi.com/view?r=eyJrIjoiM2EzZGEzODktMzRjNC00NmJmLWEzOWItZTM0MDRiYjFhNzliIiwidCI6ImRiZDY2NjRkLTRlYjktNDZlYi05OWQ4LTVjNDNiYTE1M2M2MSIsImMiOjl9&pageName=2e2eddef125ebd2d7054&hideNav=true&refreshCache=true',
    }
  }
};
