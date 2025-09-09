// src/app/services/powerbi.service.ts
import { Injectable } from '@angular/core';
import * as pbi from 'powerbi-client';

export interface PowerBiEmbedConfig {
  type: 'report' | 'dashboard' | 'tile';
  id: string; // reportId | dashboardId | tileId
  embedUrl: string;
  accessToken: string;
  pageName?: string; // optional page for reports
}

@Injectable({ providedIn: 'root' })
export class PowerBiService {
  private powerbi = new pbi.service.Service(
    pbi.factories.hpmFactory,
    pbi.factories.wpmpFactory,
    pbi.factories.routerFactory
  );

  // Embeds a Power BI artifact into the provided HTML element
  embed(el: HTMLElement, cfg: PowerBiEmbedConfig): pbi.Embed {
    const config: pbi.IEmbedConfiguration = {
      type: cfg.type,
      id: cfg.id,
      embedUrl: cfg.embedUrl,
      accessToken: cfg.accessToken,
      tokenType: pbi.models.TokenType.Embed,
      permissions: pbi.models.Permissions.All,
      settings: {
        panes: { filters: { visible: false } },
        // Allow user to interact seamlessly
        navContentPaneEnabled: true,
        background: pbi.models.BackgroundType.Transparent,
        layoutType: pbi.models.LayoutType.Custom,
      },
      pageName: cfg.pageName
    };

    return this.powerbi.embed(el, config);
  }

  reset(el: HTMLElement) {
    this.powerbi.reset(el);
  }
}
