import { Component, OnInit, ElementRef, ViewChild, OnDestroy, AfterViewInit } from '@angular/core';
import { environment } from '../../environments/environment';
import { DomSanitizer, SafeResourceUrl } from '@angular/platform-browser';
import { PowerBiService } from '../services/powerbi.service';

@Component({
  selector: 'app-insights',
  templateUrl: './insights.component.html',
  styleUrls: ['./insights.component.css'],
  standalone: false
})
export class InsightsComponent implements OnInit, OnDestroy, AfterViewInit {
  // Power BI configuration
  powerBiUrl: SafeResourceUrl | null = null;
  loading: boolean = true;
  error: string | null = null;
  
  // For SDK integration if used instead of iframe
  @ViewChild('powerbiContainer', { static: false }) powerbiContainer?: ElementRef;
  @ViewChild('powerbiIframe') powerbiIframe?: ElementRef;
  private reportInstance: any;

  constructor(
    private sanitizer: DomSanitizer,
    private powerbiService: PowerBiService
  ) {}

  ngOnInit(): void {
    this.initializePowerBI();
  }

  ngOnDestroy(): void {
    // Clean up Power BI embed if SDK approach is used
    if (this.powerbiContainer && this.reportInstance) {
      this.powerbiService.reset(this.powerbiContainer.nativeElement);
    }
  }
  
  ngAfterViewInit(): void {
    // Try to hide navigation elements after the iframe loads
    setTimeout(() => {
      this.hideNavigationElements();
      this.refreshPowerBiReport();
    }, 2000);
  }
  
  // Method to force refresh the Power BI report
  refreshPowerBiReport(): void {
    if (this.powerbiIframe?.nativeElement) {
      console.log('Refreshing Power BI report to apply theme changes');
      const iframe = this.powerbiIframe.nativeElement;
      const currentSrc = iframe.src;
      // Add a cache-busting parameter
      const refreshParam = 'refreshTheme=' + new Date().getTime();
      iframe.src = currentSrc.includes('?') 
        ? currentSrc + '&' + refreshParam
        : currentSrc + '?' + refreshParam;
    }
  }
  
  private hideNavigationElements(): void {
    try {
      if (this.powerbiIframe?.nativeElement) {
        console.log('Attempting to hide navigation elements');
        const iframe = this.powerbiIframe.nativeElement;
        
        // Try to access iframe content (may be restricted by cross-origin policy)
        iframe.onload = () => {
          try {
            const iframeDoc = iframe.contentDocument || iframe.contentWindow?.document;
            if (iframeDoc) {
              const navElements = iframeDoc.querySelectorAll('.navbar, .footer, [id*="navigation"], [class*="navigation"]');
              navElements.forEach((el: any) => {
                el.style.display = 'none';
              });
            }
          } catch (e) {
            console.warn('Could not access iframe content due to same-origin policy', e);
          }
        };
      }
    } catch (err) {
      console.warn('Error trying to hide navigation elements:', err);
    }
  }

  private initializePowerBI(): void {
    try {
      console.log('Initializing Power BI with environment:', environment);
      const config = environment.powerBi?.insights;
      console.log('Power BI config:', config);
      
      if (!config) {
        throw new Error('Power BI configuration for Insights not found');
      }

      // Handle iframe URL approach (simpler, public reports)
      if (config.iframeUrl) {
        console.log('Using iframe URL:', config.iframeUrl);
        this.powerBiUrl = this.sanitizer.bypassSecurityTrustResourceUrl(config.iframeUrl);
        console.log('Sanitized URL:', this.powerBiUrl);
        this.loading = false;
        return;
      }
      
      // Note: SDK approach is not implemented in this version
      // We're using the iframe approach only
      
      throw new Error('No valid Power BI configuration found');
      
    } catch (err: any) {
      this.error = err.message || 'Failed to initialize Power BI dashboard';
      this.loading = false;
      console.error('Power BI initialization error:', err);
    }
  }
}
