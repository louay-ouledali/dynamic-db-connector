import { ViewChild, ElementRef } from '@angular/core';
// src/app/connection-config/connection-config.component.ts
import { Component, OnInit } from '@angular/core';
import { FormBuilder, FormGroup, Validators } from '@angular/forms';
import { UserInputService } from '../services/user-input.service';
import { DatabaseConfig } from '../database-config.interface';
import { AuthService } from '../services/auth.service';
import { ToastService } from '../shared/toast.service';

@Component({
  selector: 'app-connection-config',
  templateUrl: './connection-config.component.html', // <<<--- ENSURE THIS PATH IS CORRECT
  styleUrls: ['./connection-config.component.css'],  // <<<--- ENSURE THIS PATH IS CORRECT
  standalone: false
})
export class ConnectionConfigComponent implements OnInit {
  databaseConfigForm: FormGroup;

  // Modal state for managed connection name
  showNameModal: boolean = false;
  managedConnectionName: string = '';
  pendingAddConfig: DatabaseConfig | null = null;

  message: string = '';
  messageType: 'success' | 'error' | 'info' | '' = '';
  loading: boolean = false;
  showSshDetails: boolean = false;
  translatedPath: string = ''; // To show real-time path translation

  constructor(
    private fb: FormBuilder,
    private userInputService: UserInputService,
    private authService: AuthService,
    private toastService: ToastService
  ) {
    this.databaseConfigForm = this.fb.group({
      // identifier is handled by the modal, so it's removed from the form group
      connectorType: ['mysql', Validators.required],
      host: ['host.docker.internal', Validators.required], // Docker-compatible default
      port: [3306, [Validators.required, Validators.min(1)]],
      username: ['', Validators.required],
      password: [''],
      databaseName: [''],
      instanceName: [''],
      sidOrServiceName: [''],
      connectionType: ['service'],
      serverLogFilePath: [''], // RENAMED and now a general field

      useSshTunnel: [false],
      sshHost: [''],
      sshPort: [22],
      sshUsername: [''],
      sshPassword: [''],
      sshPrivateKeyPath: [''],
      sshPassphrase: ['']
    });

    this.databaseConfigForm.get('connectorType')?.valueChanges.subscribe(type => {
      this.updateFormBasedOnConnectorType(type);
    });

    this.databaseConfigForm.get('useSshTunnel')?.valueChanges.subscribe(useSsh => {
      this.showSshDetails = useSsh;
      this.updateSshValidators(useSsh);
    });

    // Auto-detect connector type based on port
    this.databaseConfigForm.get('port')?.valueChanges.subscribe(port => {
      const portMap: { [key: number]: string } = {
        3306: 'mysql',
        5432: 'postgresql',
        1521: 'oracle',
        1433: 'sqlserver',
        0: 'h2'
      };
      if (portMap[port]) {
        this.databaseConfigForm.get('connectorType')?.setValue(portMap[port], { emitEvent: false });
        this.updateFormBasedOnConnectorType(portMap[port]);
      }
    });
  }

  ngOnInit(): void {
    this.updateFormBasedOnConnectorType(this.databaseConfigForm.get('connectorType')?.value);
    this.updateSshValidators(this.databaseConfigForm.get('useSshTunnel')?.value);
    
    // Add listener for automatic path translation
    this.setupPathTranslation();
  }

  private setupPathTranslation(): void {
    const serverLogPathControl = this.databaseConfigForm.get('serverLogFilePath');
    const connectorTypeControl = this.databaseConfigForm.get('connectorType');
    
    if (serverLogPathControl && connectorTypeControl) {
      // Listen for changes to the log path field
      serverLogPathControl.valueChanges.subscribe((value: string) => {
        if (value && this.isWindowsPath(value)) {
          const currentDbType = connectorTypeControl.value;
          const translatedPath = this.translateWindowsPathToDocker(value, currentDbType);
          
          // Update the translated path for display
          this.translatedPath = translatedPath;
          
          if (translatedPath !== value) {
            // Update the field with the translated path without triggering the listener again
            serverLogPathControl.setValue(translatedPath, { emitEvent: false });
          }
        } else {
          this.translatedPath = value || '';
        }
      });
      
      // Initialize with current value
      const currentValue = serverLogPathControl.value;
      if (currentValue) {
        const currentDbType = connectorTypeControl.value;
        this.translatedPath = this.isWindowsPath(currentValue) 
          ? this.translateWindowsPathToDocker(currentValue, currentDbType)
          : currentValue;
      }
    }
  }

  private isWindowsPath(path: string): boolean {
    return path.includes('C:\\') || path.includes('D:\\') || path.includes('E:\\') || !!path.match(/^[A-Z]:\\/);
  }

  private translateWindowsPathToDocker(windowsPath: string, dbType: string): string {
    if (!windowsPath) return '';
    
    // Common Windows to Docker path translations
    const pathMappings: { [key: string]: { [key: string]: string } } = {
      'postgresql': {
        'C:\\Program Files\\PostgreSQL\\17\\data\\log': '/host_postgres/logs',
        'C:\\Program Files\\PostgreSQL\\16\\data\\log': '/host_postgres/logs',
        'C:\\Program Files\\PostgreSQL\\15\\data\\log': '/host_postgres/logs',
        'C:\\Program Files\\PostgreSQL\\14\\data\\log': '/host_postgres/logs',
        'C:\\Program Files\\PostgreSQL\\13\\data\\log': '/host_postgres/logs',
        'C:\\temp\\postgresql_logs': '/host_postgres/logs'
      },
      'mysql': {
        'C:\\xampp\\mysql\\data': '/host_mysql/xampp/mysql/data',
        'C:\\ProgramData\\MySQL\\MySQL Server 8.0\\Data': '/host_mysql/ProgramData/MySQL/MySQL Server 8.0/Data',
        'C:\\Program Files\\MySQL\\MySQL Server 8.0\\data': '/host_mysql/Program Files/MySQL/MySQL Server 8.0/data'
      },
      'sqlserver': {
        'C:\\Program Files\\Microsoft SQL Server': '/host_sqlserver/Program Files/Microsoft SQL Server'
      },
      'oracle': {
        'C:\\app\\ouled\\product\\21c\\diag\\rdbms\\xe\\xe\\trace': '/host_oracle/ouled/product/21c/diag/rdbms/xe/xe/trace'
      }
    };

    // Check for exact matches first
    if (pathMappings[dbType] && pathMappings[dbType][windowsPath]) {
      return pathMappings[dbType][windowsPath];
    }

    // Check for partial matches and build the Docker path
    if (pathMappings[dbType]) {
      for (const windowsPrefix in pathMappings[dbType]) {
        if (windowsPath.startsWith(windowsPrefix)) {
          const dockerPrefix = pathMappings[dbType][windowsPrefix];
          const remainingPath = windowsPath.substring(windowsPrefix.length);
          return dockerPrefix + remainingPath.replace(/\\/g, '/');
        }
      }
    }

    // Generic Windows to Docker translation
    let dockerPath = windowsPath;
    
    // Replace common Windows prefixes with Docker mount paths
    if (dockerPath.startsWith('C:\\Program Files\\PostgreSQL\\')) {
      dockerPath = dockerPath.replace('C:\\Program Files\\PostgreSQL\\', '/host_postgres/logs/');
      // Remove the version and path structure, just keep the filename
      const filename = dockerPath.split('\\').pop() || dockerPath.split('/').pop();
      dockerPath = '/host_postgres/logs/' + filename;
    } else if (dockerPath.startsWith('C:\\Program Files\\MySQL\\')) {
      dockerPath = dockerPath.replace('C:\\Program Files\\MySQL\\', '/host_mysql/Program Files/MySQL/');
    } else if (dockerPath.startsWith('C:\\xampp\\')) {
      dockerPath = dockerPath.replace('C:\\xampp\\', '/host_mysql/xampp/');
    } else if (dockerPath.startsWith('C:\\ProgramData\\MySQL\\')) {
      dockerPath = dockerPath.replace('C:\\ProgramData\\MySQL\\', '/host_mysql/ProgramData/MySQL/');
    } else if (dockerPath.startsWith('C:\\Program Files\\Microsoft SQL Server\\')) {
      dockerPath = dockerPath.replace('C:\\Program Files\\Microsoft SQL Server\\', '/host_sqlserver/Program Files/Microsoft SQL Server/');
    } else if (dockerPath.startsWith('C:\\app\\')) {
      dockerPath = dockerPath.replace('C:\\app\\', '/host_oracle/');
    } else if (dockerPath.startsWith('C:\\temp\\postgresql_logs\\')) {
      dockerPath = dockerPath.replace('C:\\temp\\postgresql_logs\\', '/host_postgres/logs/');
    } else {
      // Generic C:\ to /host/ translation
      dockerPath = dockerPath.replace('C:\\', '/host/');
    }

    // Convert all backslashes to forward slashes
    dockerPath = dockerPath.replace(/\\/g, '/');
    
    return dockerPath;
  }

  private updateFormBasedOnConnectorType(connectorType: string): void {
    const portControl = this.databaseConfigForm.get('port');
    const databaseNameControl = this.databaseConfigForm.get('databaseName');
    const instanceNameControl = this.databaseConfigForm.get('instanceName');
    const sidOrServiceNameControl = this.databaseConfigForm.get('sidOrServiceName');
    const connectionTypeControl = this.databaseConfigForm.get('connectionType');
    const serverLogPathControl = this.databaseConfigForm.get('serverLogFilePath'); // Get log path control

    databaseNameControl?.clearValidators();
    instanceNameControl?.clearValidators();
    sidOrServiceNameControl?.clearValidators();
    connectionTypeControl?.clearValidators();

    databaseNameControl?.setValue('');
    instanceNameControl?.setValue('');
    sidOrServiceNameControl?.setValue('');
    connectionTypeControl?.setValue('service');

    let defaultPort: number | null = null;
    let defaultLogPath: string = ''; // Variable for default log path

    switch (connectorType) {
      case 'mysql':
        defaultPort = 3306;
        defaultLogPath = '/host_mysql/xampp/mysql/data/mysql_error.log'; // Docker-compatible default
        databaseNameControl?.setValidators(Validators.required);
        break;
      case 'postgresql':
        defaultPort = 5432;
        defaultLogPath = 'C:\\Program Files\\PostgreSQL\\17\\data\\log\\postgresql-2025-07-28_084432.log'; // Windows path - will auto-translate to Docker path
        databaseNameControl?.setValidators(Validators.required);
        break;
      case 'oracle':
        defaultPort = 1521;
        defaultLogPath = '/host_oracle/ouled/product/21c/diag/rdbms/xe/xe/trace/alert_xe.log'; // Docker-compatible path
        sidOrServiceNameControl?.setValidators(Validators.required);
        connectionTypeControl?.setValidators(Validators.required);
        // Set Docker-compatible defaults for Oracle
        this.databaseConfigForm.get('host')?.setValue('host.docker.internal');
        this.databaseConfigForm.get('sidOrServiceName')?.setValue('XEPDB1');
        this.databaseConfigForm.get('connectionType')?.setValue('service');
        break;
      case 'h2':
        defaultPort = 0;
        defaultLogPath = ''; // No file log for in-memory
        break;
      case 'sqlserver':
        defaultPort = 1433;
        defaultLogPath = '/host_sqlserver/Program Files/Microsoft SQL Server/MSSQL16.MSSQLSERVER/MSSQL/Log/ERRORLOG'; // Docker-compatible default
        databaseNameControl?.setValidators(Validators.required);
        break;
      default:
        defaultPort = null;
        defaultLogPath = '';
    }

    if (portControl && defaultPort !== null) {
      portControl.setValue(defaultPort);
    }
    
    // Set the default log path value
    if (serverLogPathControl) {
        serverLogPathControl.setValue(defaultLogPath);
    }

    databaseNameControl?.updateValueAndValidity();
    instanceNameControl?.updateValueAndValidity();
    sidOrServiceNameControl?.updateValueAndValidity();
    connectionTypeControl?.updateValueAndValidity();
  }

  private updateSshValidators(useSsh: boolean): void {
    const sshHostControl = this.databaseConfigForm.get('sshHost');
    const sshPortControl = this.databaseConfigForm.get('sshPort');
    const sshUsernameControl = this.databaseConfigForm.get('sshUsername');

    if (useSsh) {
      sshHostControl?.setValidators(Validators.required);
      sshPortControl?.setValidators([Validators.required, Validators.min(1)]);
      sshUsernameControl?.setValidators(Validators.required);
    } else {
      sshHostControl?.clearValidators();
      sshPortControl?.clearValidators();
      sshUsernameControl?.clearValidators();
      sshHostControl?.setValue('');
      sshPortControl?.setValue(22);
      sshUsernameControl?.setValue('');
      this.databaseConfigForm.get('sshPassword')?.setValue('');
      this.databaseConfigForm.get('sshPrivateKeyPath')?.setValue('');
      this.databaseConfigForm.get('sshPassphrase')?.setValue('');
    }
    sshHostControl?.updateValueAndValidity();
    sshPortControl?.updateValueAndValidity();
    sshUsernameControl?.updateValueAndValidity();
  }

  handleTestConnection(): void {
    if (this.databaseConfigForm.invalid) {
      this.setMessage('Please fill in all required fields correctly.', 'error');
      this.databaseConfigForm.markAllAsTouched();
      return;
    }

    this.setLoading(true);
    const config: DatabaseConfig = this.databaseConfigForm.value;
    this.userInputService.testConnection(config).subscribe({
      next: (res) => {
        this.setMessage(`Test Connection Successful: ${res}`, 'success');
      },
      error: (err) => {
        this.setMessage(`Test Connection Failed: ${err.message}`, 'error');
      }
    }).add(() => this.setLoading(false));
  }

  handleAddDatabase(): void {
    if (this.databaseConfigForm.invalid) {
      this.setMessage('Please fill in all required fields correctly.', 'error');
      this.databaseConfigForm.markAllAsTouched();
      return;
    }
    this.pendingAddConfig = this.databaseConfigForm.value;
    this.managedConnectionName = '';
    this.showNameModal = true;
  }

  confirmAddDatabase(): void {
    if (!this.managedConnectionName) {
      this.setMessage('Managed connection name is required.', 'error');
      return;
    }
    if (!this.pendingAddConfig) return;
    this.setLoading(true);
    
    this.userInputService.addDatabase(this.managedConnectionName, this.pendingAddConfig).subscribe({
      next: (res) => {
        this.setMessage(`Add Database Successful: ${res}`, 'success');
        this.databaseConfigForm.reset({
          connectorType: 'mysql',
          host: 'localhost',
          port: 3306,
          username: '',
          password: '',
          databaseName: '',
          instanceName: '',
          sidOrServiceName: '',
          connectionType: 'service',
          serverLogFilePath: '',
          useSshTunnel: false,
          sshHost: '',
          sshPort: 22,
          sshUsername: '',
          sshPassword: '',
          sshPrivateKeyPath: '',
          sshPassphrase: ''
        });
        this.updateFormBasedOnConnectorType('mysql');
        this.updateSshValidators(false);
        this.showNameModal = false;
        this.pendingAddConfig = null;
        this.managedConnectionName = '';
      },
      error: (err) => {
        this.setMessage(`Add Database Failed: ${err.message}`, 'error');
      }
    }).add(() => this.setLoading(false));
  }

  cancelAddDatabase(): void {
    this.showNameModal = false;
    this.pendingAddConfig = null;
    this.managedConnectionName = '';
  }

  private setMessage(msg: string, type: 'success' | 'error' | 'info', duration: number = 7000): void {
    // Use shared toast service
    if (type === 'error') {
      this.toastService.showError(msg);
    } else if (type === 'success') {
      this.toastService.showSuccess(msg);
    } else {
      this.toastService.showInfo(msg);
    }
  }

  private setLoading(isLoading: boolean): void {
    this.loading = isLoading;
  }
}
